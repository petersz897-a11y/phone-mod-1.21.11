package dev.craftphone.voice;

import com.sun.jna.Callback;
import com.sun.jna.CallbackReference;
import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.Guid.GUID;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.LongByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * What Windows is playing, as 48 kHz stereo: either everything on an output device (WASAPI loopback) or only one
 * process and its direct children, not their children (measured; process loopback, Windows 10 2004+). Windows converts sample rate and channels.
 * Plain COM calls through the JNA that ships with Minecraft. One daemon thread owns all native objects; it reopens by
 * itself when the default device changes, the device is unplugged, or another app releases exclusive mode.
 */
public final class LoopbackCapture implements AutoCloseable {
    /** Called on the capture thread. Nothing is delivered while nothing plays. startNanos: System.nanoTime() of the first frame. */
    public interface Sink { void audio(short[] stereo, int frames, long startNanos); }

    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    private static final int RATE = AudioEngine.RATE, CHECK_DEVICE_MS = 100, REOPEN_MS = 250;
    private static final int CLSCTX_ALL = 23, RENDER = 0, CONSOLE = 0, ACTIVE = 1;
    private static final int LOOPBACK = 0x00020000, EVENT = 0x00040000, AUTOCONVERT = 0x80000000, GOOD_SRC = 0x08000000;
    private static final int SILENT = 2, TIMESTAMP_ERROR = 4;
    private static final int E_NOINTERFACE = 0x80004002, E_NOTFOUND = 0x80070490, DEVICE_INVALIDATED = 0x88890004, DEVICE_IN_USE = 0x8889000A, NOT_ALLOWED = 0x8889000E;
    private static final GUID ENUMERATOR = GUID.fromString("{BCDE0395-E52F-467C-8E3D-C4579291692E}"), I_ENUMERATOR = GUID.fromString("{A95664D2-9614-4F35-A746-DE8DB63617E6}"),
            I_CLIENT = GUID.fromString("{1CB9AD4C-DBFA-4C32-B178-C2F568A703B2}"), I_CAPTURE = GUID.fromString("{C8ADBD64-E71E-48A0-A4DE-185C395CD317}");

    private static final class AudioException extends Exception {
        AudioException(String m) { super(m, null, false, false); }
    }

    private final long pid; // -1: a whole device
    private final String device; // friendly name; null: the default output
    private final Sink sink;
    private final Thread thread;
    private final CountDownLatch firstTry = new CountDownLatch(1);
    private volatile boolean closed, active;
    private volatile String error, deviceName;

    private LoopbackCapture(long pid, String device, Sink sink) {
        this.pid = pid;
        this.device = device == null || device.isEmpty() ? null : device;
        this.sink = sink;
        thread = new Thread(this::run, "CraftPhone-Loopback");
        thread.setDaemon(true);
        thread.setPriority(Thread.MAX_PRIORITY); // little work, but a late packet is a gap in a recording
        thread.start();
    }

    /** Everything the output device plays; {@code name} null or empty follows the Windows default. */
    public static LoopbackCapture device(String name, Sink sink) { return new LoopbackCapture(-1, name, sink); }

    /** Only what this process and its direct children play: not the phone's browser, whose sound comes from a grandchild. */
    public static LoopbackCapture process(long pid, Sink sink) { return new LoopbackCapture(pid, null, sink); }

    public static boolean supported() { return System.getProperty("os.name", "").startsWith("Windows") && Native.POINTER_SIZE == 8; }

    /** True while capturing (also when nothing plays). */
    public boolean active() { return active; }
    /** Why it is not capturing now, or null. It keeps retrying. */
    public String error() { return error; }
    /** The output device being captured, or null. */
    public String deviceName() { return deviceName; }

    /** Waits for the first attempt to open; returns whether it worked. */
    public boolean awaitOpen(long ms) {
        try { return firstTry.await(ms, TimeUnit.MILLISECONDS) && active; }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
    }

    @Override public void close() {
        closed = true;
        thread.interrupt();
        if (Thread.currentThread() == thread) return;
        try { thread.join(1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    // ---- capture thread ----

    private void run() {
        if (!supported()) { error = "only available on Windows"; firstTry.countDown(); return; }
        try {
            Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_MULTITHREADED);
        } catch (Throwable t) { error = "JNA is not available: " + t; firstTry.countDown(); return; }
        try {
            while (!closed) {
                try (Stream s = new Stream()) {
                    s.open();
                    error = null;
                    active = true;
                    firstTry.countDown();
                    s.pump();
                } catch (AudioException e) {
                    if (!e.getMessage().equals(error)) LOG.info("[CraftPhone] Loopback capture: {}", e.getMessage());
                    error = e.getMessage();
                } catch (Throwable t) { // a missing export, a native fault: this feature is off, nothing else
                    LOG.warn("[CraftPhone] Loopback capture failed", t);
                    error = t.toString();
                    return;
                } finally {
                    active = false;
                    firstTry.countDown();
                }
                if (!closed && error != null) try { Thread.sleep(REOPEN_MS); } catch (InterruptedException e) { return; }
            }
        } finally { Ole32.INSTANCE.CoUninitialize(); }
    }

    /** The native objects of one open stream. */
    private final class Stream implements AutoCloseable {
        private final List<Pointer> com = new ArrayList<>(); // released in reverse order
        private Pointer enumerator, client, capture;
        private HANDLE event;
        private String id;

        void open() throws AudioException {
            if (pid >= 0) {
                client = keep(activateProcess(pid));
                deviceName = null;
            } else {
                PointerByReference p = new PointerByReference();
                check(Ole32.INSTANCE.CoCreateInstance(ENUMERATOR, null, CLSCTX_ALL, I_ENUMERATOR, p).intValue(), "device list");
                enumerator = keep(p.getValue());
                Pointer dev = keep(device == null ? defaultDevice() : find(device));
                id = id(dev);
                deviceName = friendlyName(dev);
                check(call(dev, 3, I_CLIENT, CLSCTX_ALL, null, p), "output device");
                client = keep(p.getValue());
            }
            Memory format = new Memory(18); // WAVEFORMATEX: PCM, 48 kHz, stereo, 16 bit
            format.setShort(0, (short) 1);
            format.setShort(2, (short) 2);
            format.setInt(4, RATE);
            format.setInt(8, RATE * 4);
            format.setShort(12, (short) 4);
            format.setShort(14, (short) 16);
            format.setShort(16, (short) 0);
            check(call(client, 3, 0, LOOPBACK | EVENT | AUTOCONVERT | GOOD_SRC, 2_000_000L, 0L, format, null), "loopback stream"); // up to 200 ms buffered
            event = Kernel32.INSTANCE.CreateEvent(null, false, false, null);
            check(call(client, 13, event), "loopback event");
            PointerByReference p = new PointerByReference();
            check(call(client, 14, I_CAPTURE, p), "capture service");
            capture = keep(p.getValue());
            check(call(client, 10), "start");
        }

        void pump() throws AudioException {
            IntByReference frames = new IntByReference(), flags = new IntByReference();
            LongByReference position = new LongByReference(), qpc = new LongByReference();
            PointerByReference data = new PointerByReference();
            short[] pcm = new short[RATE / 50 * 2];
            long checkAt = 0;
            while (!closed) {
                Kernel32.INSTANCE.WaitForSingleObject(event, 20);
                while (!closed) {
                    check(call(capture, 5, frames), "read");
                    if (frames.getValue() == 0) break;
                    check(call(capture, 3, data, frames, flags, position, qpc), "read");
                    int n = frames.getValue(), f = flags.getValue();
                    if (pcm.length < n * 2) pcm = new short[n * 2];
                    if ((f & SILENT) != 0) java.util.Arrays.fill(pcm, 0, n * 2, (short) 0);
                    else data.getValue().read(0, pcm, 0, n * 2);
                    check(call(capture, 4, n), "read");
                    // Java's nanoTime on Windows is the same performance counter (WASAPI reports it in 100 ns units).
                    long now = System.nanoTime(), start = qpc.getValue() * 100;
                    if ((f & TIMESTAMP_ERROR) != 0 || Math.abs(now - start) > 1_000_000_000L) start = now - n * 1_000_000_000L / RATE;
                    sink.audio(pcm, n, start);
                }
                if (pid < 0 && device == null && System.nanoTime() - checkAt > CHECK_DEVICE_MS * 1_000_000L) {
                    checkAt = System.nanoTime();
                    Pointer now = defaultDevice();
                    try { if (!id(now).equals(id)) return; } finally { call(now, 2); } // the default changed: reopen on the new one
                }
            }
        }

        private Pointer keep(Pointer p) { com.add(p); return p; }

        private Pointer defaultDevice() throws AudioException {
            PointerByReference p = new PointerByReference();
            check(call(enumerator, 4, RENDER, CONSOLE, p), "no output device");
            return p.getValue();
        }

        private Pointer find(String name) throws AudioException {
            PointerByReference p = new PointerByReference();
            IntByReference n = new IntByReference();
            check(call(enumerator, 3, RENDER, ACTIVE, p), "device list");
            Pointer all = p.getValue();
            try {
                check(call(all, 3, n), "device list");
                for (int i = 0; i < n.getValue(); i++) {
                    check(call(all, 4, i, p), "device list");
                    if (name.equals(friendlyName(p.getValue()))) return p.getValue();
                    call(p.getValue(), 2);
                }
            } finally { call(all, 2); }
            throw new AudioException("the chosen speaker is not connected");
        }

        @Override public void close() {
            if (client != null) call(client, 11);
            for (int i = com.size() - 1; i >= 0; i--) call(com.get(i), 2);
            if (event != null) Kernel32.INSTANCE.CloseHandle(event);
        }
    }

    // ---- COM through JNA ----

    /** Calls method number {@code slot} of a COM object. */
    private static int call(Pointer object, int slot, Object... args) {
        Object[] a = new Object[args.length + 1];
        a[0] = object;
        System.arraycopy(args, 0, a, 1, args.length);
        return Function.getFunction(object.getPointer(0).getPointer((long) slot * Native.POINTER_SIZE), Function.ALT_CONVENTION).invokeInt(a);
    }

    private static void check(int hr, String what) throws AudioException {
        if (hr >= 0) return;
        throw new AudioException(switch (hr) {
            case E_NOTFOUND -> "no output device";
            case DEVICE_INVALIDATED -> "the output device was unplugged or changed";
            case DEVICE_IN_USE, NOT_ALLOWED -> "another app uses the output device exclusively";
            default -> what + " failed (0x" + Integer.toHexString(hr) + ")";
        });
    }

    private static String id(Pointer dev) throws AudioException {
        PointerByReference p = new PointerByReference();
        check(call(dev, 5, p), "device id");
        String s = p.getValue().getWideString(0);
        Ole32.INSTANCE.CoTaskMemFree(p.getValue());
        return s;
    }

    private static String friendlyName(Pointer dev) throws AudioException {
        PointerByReference p = new PointerByReference();
        check(call(dev, 4, 0, p), "device name");
        Pointer store = p.getValue();
        try {
            Memory key = new Memory(20), value = new Memory(24); // PROPERTYKEY PKEY_Device_FriendlyName; PROPVARIANT
            GUID g = GUID.fromString("{A45C254E-DF1C-4EFD-8020-67D146A850E0}");
            key.setInt(0, g.Data1);
            key.setShort(4, g.Data2);
            key.setShort(6, g.Data3);
            key.write(8, g.Data4, 0, 8);
            key.setInt(16, 14);
            value.clear();
            check(call(store, 5, key, value), "device name");
            Pointer s = value.getPointer(8);
            if (s == null) return "";
            String name = s.getWideString(0);
            Ole32.INSTANCE.CoTaskMemFree(s);
            return name;
        } finally { call(store, 2); }
    }

    // ---- process loopback: the client is delivered through a COM callback object ----

    interface Mmdevapi extends StdCallLibrary {
        int ActivateAudioInterfaceAsync(WString path, GUID iid, Pointer params, Pointer handler, PointerByReference operation);
    }
    public interface QueryInterface extends StdCallLibrary.StdCallCallback { int invoke(Pointer self, Pointer iid, Pointer out); }
    public interface RefCount extends StdCallLibrary.StdCallCallback { int invoke(Pointer self); }
    public interface Completed extends StdCallLibrary.StdCallCallback { int invoke(Pointer self, Pointer operation); }

    /** One immortal handler shared by all activations (one at a time), so its lifetime needs no reference counting. */
    private static final class Handler {
        static final List<GUID> IIDS = List.of(GUID.fromString("{00000000-0000-0000-C000-000000000046}"), // IUnknown
                GUID.fromString("{94EA2B94-E9CC-49E0-C0FF-EE64CA8F5B90}"),  // IAgileObject: may be called from any thread
                GUID.fromString("{41D949AB-9862-444A-80F6-C261334DA5EB}")); // IActivateAudioInterfaceCompletionHandler
        static final Mmdevapi API = Native.load("Mmdevapi", Mmdevapi.class);
        static volatile CountDownLatch done;
        static final QueryInterface QUERY = (self, iid, out) -> {
            boolean known = IIDS.contains(new GUID(iid));
            out.setPointer(0, known ? self : null);
            return known ? 0 : E_NOINTERFACE;
        };
        static final RefCount REF = self -> 1;
        static final Completed COMPLETED = (self, op) -> { done.countDown(); return 0; };
        static final Memory TABLE = new Memory(4L * Native.POINTER_SIZE), OBJECT = new Memory(Native.POINTER_SIZE);
        static {
            Callback[] methods = {QUERY, REF, REF, COMPLETED};
            for (int i = 0; i < methods.length; i++) TABLE.setPointer((long) i * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(methods[i]));
            OBJECT.setPointer(0, TABLE);
        }
    }

    private static Pointer activateProcess(long pid) throws AudioException {
        synchronized (Handler.class) {
            Memory params = new Memory(12), variant = new Memory(24); // AUDIOCLIENT_ACTIVATION_PARAMS in a VT_BLOB PROPVARIANT
            params.setInt(0, 1); // process loopback
            params.setInt(4, (int) pid);
            params.setInt(8, 0); // include the process tree
            variant.clear();
            variant.setShort(0, (short) 65);
            variant.setInt(8, 12);
            variant.setPointer(16, params);
            Handler.done = new CountDownLatch(1);
            PointerByReference op = new PointerByReference(), unknown = new PointerByReference();
            check(Handler.API.ActivateAudioInterfaceAsync(new WString("VAD\\Process_Loopback"), I_CLIENT, variant, Handler.OBJECT, op), "game-only capture (needs Windows 10 2004 or newer)");
            try {
                if (!Handler.done.await(3, TimeUnit.SECONDS)) throw new AudioException("game-only capture did not answer");
                IntByReference result = new IntByReference();
                check(call(op.getValue(), 3, result, unknown), "game-only capture");
                check(result.getValue(), "game-only capture (needs Windows 10 2004 or newer)");
                return unknown.getValue();
            } catch (InterruptedException e) {
                throw new AudioException("interrupted");
            } finally { call(op.getValue(), 2); }
        }
    }
}
