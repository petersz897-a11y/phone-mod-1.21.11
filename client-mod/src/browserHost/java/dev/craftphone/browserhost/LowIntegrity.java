package dev.craftphone.browserhost;

import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

/**
 * Lowers this process's own token to Windows' Low integrity level before Chromium is loaded, so every Chromium
 * process inherits it. A Low process can't write to anything labelled Medium (almost everything the user owns:
 * home folder, game folder, mods) unless the folder was explicitly given a Low label. Reading is not restricted.
 */
final class LowIntegrity {
    static final String LOW = "S-1-16-4096";
    private static final int TOKEN_QUERY = 0x0008, TOKEN_ADJUST_DEFAULT = 0x0080, TOKEN_INTEGRITY_LEVEL = 25, SE_GROUP_INTEGRITY = 0x20;

    private interface Advapi32 extends Library {
        Advapi32 I = Native.load("advapi32", Advapi32.class);
        boolean OpenProcessToken(Pointer process, int access, PointerByReference token);
        boolean ConvertStringSidToSidW(WString sid, PointerByReference out);
        boolean ConvertSidToStringSidW(Pointer sid, PointerByReference out);
        int GetLengthSid(Pointer sid);
        boolean SetTokenInformation(Pointer token, int infoClass, Pointer info, int length);
        boolean GetTokenInformation(Pointer token, int infoClass, Pointer info, int length, IntByReference returned);
    }

    private interface Kernel32 extends Library {
        Kernel32 I = Native.load("kernel32", Kernel32.class);
        Pointer GetCurrentProcess();
        boolean CloseHandle(Pointer handle);
        Pointer LocalFree(Pointer mem);
    }

    private LowIntegrity() {}

    /** Drops this process to Low integrity. Throws with the Windows error code if Windows refuses. */
    static void lower() {
        PointerByReference token = new PointerByReference();
        if (!Advapi32.I.OpenProcessToken(Kernel32.I.GetCurrentProcess(), TOKEN_QUERY | TOKEN_ADJUST_DEFAULT, token))
            throw new IllegalStateException("OpenProcessToken failed, error " + Native.getLastError());
        PointerByReference sid = new PointerByReference();
        try {
            if (!Advapi32.I.ConvertStringSidToSidW(new WString(LOW), sid))
                throw new IllegalStateException("ConvertStringSidToSid failed, error " + Native.getLastError());
            Memory label = new Memory(16); // TOKEN_MANDATORY_LABEL { SID_AND_ATTRIBUTES { PSID Sid; DWORD Attributes; } } on x64
            label.clear();
            label.setPointer(0, sid.getValue());
            label.setInt(Native.POINTER_SIZE, SE_GROUP_INTEGRITY);
            int size = (int) label.size() + Advapi32.I.GetLengthSid(sid.getValue());
            if (!Advapi32.I.SetTokenInformation(token.getValue(), TOKEN_INTEGRITY_LEVEL, label, size))
                throw new IllegalStateException("SetTokenInformation(TokenIntegrityLevel) failed, error " + Native.getLastError());
        } finally {
            if (sid.getValue() != null) Kernel32.I.LocalFree(sid.getValue());
            Kernel32.I.CloseHandle(token.getValue());
        }
        String now = current();
        if (!LOW.equals(now)) throw new IllegalStateException("integrity level is " + now + " after lowering");
    }

    /** This process's integrity SID, e.g. "S-1-16-4096" (Low) or "S-1-16-8192" (Medium). */
    static String current() {
        PointerByReference token = new PointerByReference();
        if (!Advapi32.I.OpenProcessToken(Kernel32.I.GetCurrentProcess(), TOKEN_QUERY, token)) return "unknown";
        try {
            Memory buf = new Memory(256);
            if (!Advapi32.I.GetTokenInformation(token.getValue(), TOKEN_INTEGRITY_LEVEL, buf, (int) buf.size(), new IntByReference())) return "unknown";
            PointerByReference str = new PointerByReference();
            if (!Advapi32.I.ConvertSidToStringSidW(buf.getPointer(0), str)) return "unknown";
            String s = str.getValue().getWideString(0);
            Kernel32.I.LocalFree(str.getValue());
            return s;
        } finally {
            Kernel32.I.CloseHandle(token.getValue());
        }
    }
}
