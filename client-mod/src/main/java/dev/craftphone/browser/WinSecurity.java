package dev.craftphone.browser;

import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** Windows-only pieces of the browser's protection: integrity labels, reading a process's integrity, Mark of the Web. */
public final class WinSecurity {
    public static final String LOW = "S-1-16-4096", MEDIUM = "S-1-16-8192";
    private static final int PROCESS_QUERY_LIMITED_INFORMATION = 0x1000, TOKEN_QUERY = 0x0008, TOKEN_INTEGRITY_LEVEL = 25;

    private interface Advapi32 extends Library {
        Advapi32 I = Native.load("advapi32", Advapi32.class);
        boolean OpenProcessToken(Pointer process, int access, PointerByReference token);
        boolean GetTokenInformation(Pointer token, int infoClass, Pointer info, int length, IntByReference returned);
        boolean ConvertSidToStringSidW(Pointer sid, PointerByReference out);
    }

    private interface Kernel32 extends Library {
        Kernel32 I = Native.load("kernel32", Kernel32.class);
        Pointer OpenProcess(int access, boolean inherit, int pid);
        boolean CloseHandle(Pointer handle);
        Pointer LocalFree(Pointer mem);
    }

    private WinSecurity() {}

    public static boolean windows() { return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win"); }

    /** Integrity SID of another process ("S-1-16-4096" = Low), read from outside; null if it can't be read. */
    public static String integrityOf(long pid) {
        Pointer proc = Kernel32.I.OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, (int) pid);
        if (proc == null) return null;
        PointerByReference token = new PointerByReference();
        try {
            if (!Advapi32.I.OpenProcessToken(proc, TOKEN_QUERY, token)) return null;
            try {
                Memory buf = new Memory(256);
                if (!Advapi32.I.GetTokenInformation(token.getValue(), TOKEN_INTEGRITY_LEVEL, buf, (int) buf.size(), new IntByReference())) return null;
                PointerByReference str = new PointerByReference();
                if (!Advapi32.I.ConvertSidToStringSidW(buf.getPointer(0), str)) return null;
                String s = str.getValue().getWideString(0);
                Kernel32.I.LocalFree(str.getValue());
                return s;
            } finally { Kernel32.I.CloseHandle(token.getValue()); }
        } finally { Kernel32.I.CloseHandle(proc); }
    }

    /**
     * Gives one folder (and everything in it) a Low integrity label so the Low helper may write there. Only ever
     * called on folders the browser owns, never on a parent like the game folder or LOCALAPPDATA.
     * Never add /T: icacls would follow a junction that a hacked page left in the folder and unlock the files behind
     * it. Windows passes the inheritable label on to what is really inside by itself.
     */
    public static void labelLow(Path dir) throws IOException {
        Files.createDirectories(dir);
        Process p = new ProcessBuilder("icacls", dir.toAbsolutePath().toString(), "/setintegritylevel", "(OI)(CI)L", "/Q")
                .redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        try {
            if (!p.waitFor(30, TimeUnit.SECONDS) || p.exitValue() != 0) throw new IOException("icacls could not label " + dir + ": " + out.strip());
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
    }

    /** Marks a downloaded file as coming from the Internet (ZoneId=3), so Windows SmartScreen and Office checks apply. */
    public static void markOfTheWeb(Path file, String url) throws IOException {
        String referrer = url == null ? "" : url;
        String zone = "[ZoneTransfer]\r\nZoneId=3\r\n" + (referrer.isEmpty() ? "" : "HostUrl=" + referrer + "\r\n");
        // java.nio refuses ':' in paths; java.io passes the alternate data stream name through to Windows.
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(file.toAbsolutePath() + ":Zone.Identifier")) {
            out.write(zone.getBytes(StandardCharsets.US_ASCII));
        }
    }

    /** The Zone.Identifier stream of a file, or null if it has none. */
    public static String zoneIdentifier(Path file) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(file.toAbsolutePath() + ":Zone.Identifier")) {
            return new String(in.readAllBytes(), StandardCharsets.US_ASCII);
        } catch (IOException e) { return null; }
    }
}
