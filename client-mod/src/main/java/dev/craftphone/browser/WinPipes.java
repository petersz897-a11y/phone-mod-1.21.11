package dev.craftphone.browser;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Two pipes to a program about to be started, which gets its two ends by number. Java only connects a program's
 * standard input and output, and the browser wants others. Close this once the program runs: its ends are then its own,
 * so either side notices when the other is gone.
 */
final class WinPipes implements AutoCloseable {
    private interface Kernel32 extends StdCallLibrary {
        Kernel32 I = Native.load("kernel32", Kernel32.class);
        boolean CreatePipe(PointerByReference read, PointerByReference write, Pointer security, int size);
        boolean SetHandleInformation(Pointer handle, int mask, int flags);
        boolean ReadFile(Pointer file, Pointer buffer, int length, IntByReference read, Pointer overlapped);
        boolean WriteFile(Pointer file, Pointer buffer, int length, IntByReference written, Pointer overlapped);
        boolean CloseHandle(Pointer handle);
    }

    private static final int INHERIT = 1, SIZE = 4 << 20;
    private final Pointer childRead, childWrite, ourRead, ourWrite;

    WinPipes() throws IOException {
        Pointer[] down = pipe(), up = pipe();
        childRead = down[0];
        ourWrite = down[1];
        ourRead = up[0];
        childWrite = up[1];
        for (Pointer p : new Pointer[]{childRead, childWrite}) Kernel32.I.SetHandleInformation(p, INHERIT, INHERIT);
    }

    private static Pointer[] pipe() throws IOException {
        PointerByReference read = new PointerByReference(), write = new PointerByReference();
        if (!Kernel32.I.CreatePipe(read, write, null, SIZE)) throw new IOException("Windows gave no pipe");
        return new Pointer[]{read.getValue(), write.getValue()};
    }

    long childRead() { return Pointer.nativeValue(childRead); }
    long childWrite() { return Pointer.nativeValue(childWrite); }

    InputStream in() {
        return new InputStream() {
            private final Memory memory = new Memory(SIZE);
            private final IntByReference count = new IntByReference();

            @Override public int read(byte[] b, int off, int len) {
                if (!Kernel32.I.ReadFile(ourRead, memory, Math.min(len, SIZE), count, null)) return -1; // the other side is gone
                memory.read(0, b, off, count.getValue());
                return count.getValue();
            }

            @Override public int read() { byte[] one = new byte[1]; return read(one, 0, 1) < 1 ? -1 : one[0] & 0xFF; }
            @Override public void close() { Kernel32.I.CloseHandle(ourRead); }
        };
    }

    OutputStream out() {
        return new OutputStream() {
            @Override public void write(byte[] b, int off, int len) throws IOException {
                if (len == 0) return;
                try (Memory memory = new Memory(len)) {
                    memory.write(0, b, off, len);
                    IntByReference count = new IntByReference();
                    for (int done = 0; done < len; done += count.getValue())
                        if (!Kernel32.I.WriteFile(ourWrite, memory.share(done), len - done, count, null)) throw new IOException("The browser was closed");
                }
            }

            @Override public void write(int b) throws IOException { write(new byte[]{(byte) b}, 0, 1); }
            @Override public void close() { Kernel32.I.CloseHandle(ourWrite); }
        };
    }

    @Override public void close() {
        Kernel32.I.CloseHandle(childRead);
        Kernel32.I.CloseHandle(childWrite);
    }
}
