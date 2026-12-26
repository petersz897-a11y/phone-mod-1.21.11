//? file <1.19.3
package dev.craftphone.compat;

import net.minecraft.util.math.Matrix4f;

import java.nio.FloatBuffer;

/** These versions have their own matrix class; the phone calculates with JOML (which it brings along), as newer versions do. */
public final class Joml {
    private Joml() {}

    public static org.joml.Matrix4f of(Matrix4f m) {
        FloatBuffer columns = FloatBuffer.allocate(16);
        m.writeColumnMajor(columns);
        return new org.joml.Matrix4f().set(columns.array());
    }

    public static Matrix4f mc(org.joml.Matrix4f m) {
        Matrix4f out = new Matrix4f();
        out.readColumnMajor(FloatBuffer.wrap(m.get(new float[16])));
        return out;
    }
}
