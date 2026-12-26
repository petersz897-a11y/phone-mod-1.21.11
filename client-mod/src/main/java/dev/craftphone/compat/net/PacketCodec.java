//? file <1.20.5
package dev.craftphone.compat.net;

import com.mojang.datafixers.util.Function3;
import com.mojang.datafixers.util.Function4;
import net.minecraft.network.PacketByteBuf;

import java.util.function.BiFunction;
import java.util.function.Function;

/** Reads and writes one value. */
public interface PacketCodec<T> {
    T decode(PacketByteBuf buf);

    void encode(PacketByteBuf buf, T value);

    static <T> PacketCodec<T> of(Function<PacketByteBuf, T> read, java.util.function.BiConsumer<PacketByteBuf, T> write) {
        return new PacketCodec<>() {
            @Override public T decode(PacketByteBuf buf) { return read.apply(buf); }
            @Override public void encode(PacketByteBuf buf, T value) { write.accept(buf, value); }
        };
    }

    static <T, A, B> PacketCodec<T> tuple(PacketCodec<A> a, Function<T, A> getA, PacketCodec<B> b, Function<T, B> getB, BiFunction<A, B, T> make) {
        return of(buf -> make.apply(a.decode(buf), b.decode(buf)), (buf, v) -> { a.encode(buf, getA.apply(v)); b.encode(buf, getB.apply(v)); });
    }

    static <T, A, B, C> PacketCodec<T> tuple(PacketCodec<A> a, Function<T, A> getA, PacketCodec<B> b, Function<T, B> getB, PacketCodec<C> c, Function<T, C> getC, Function3<A, B, C, T> make) {
        return of(buf -> make.apply(a.decode(buf), b.decode(buf), c.decode(buf)),
                (buf, v) -> { a.encode(buf, getA.apply(v)); b.encode(buf, getB.apply(v)); c.encode(buf, getC.apply(v)); });
    }

    static <T, A, B, C, D> PacketCodec<T> tuple(PacketCodec<A> a, Function<T, A> getA, PacketCodec<B> b, Function<T, B> getB, PacketCodec<C> c, Function<T, C> getC, PacketCodec<D> d, Function<T, D> getD, Function4<A, B, C, D, T> make) {
        return of(buf -> make.apply(a.decode(buf), b.decode(buf), c.decode(buf), d.decode(buf)),
                (buf, v) -> { a.encode(buf, getA.apply(v)); b.encode(buf, getB.apply(v)); c.encode(buf, getC.apply(v)); d.encode(buf, getD.apply(v)); });
    }
}
