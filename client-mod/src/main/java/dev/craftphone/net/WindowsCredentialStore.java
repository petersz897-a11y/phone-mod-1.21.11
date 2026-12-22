package dev.craftphone.net;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;

import java.nio.charset.StandardCharsets;

/** Windows Credential Manager (generic credentials of the current user) through Advapi32, via the JNA that ships with Minecraft. */
final class WindowsCredentialStore implements CredentialStore {
    private static final int CRED_TYPE_GENERIC = 1, CRED_PERSIST_LOCAL_MACHINE = 2, ERROR_NOT_FOUND = 1168;

    @Structure.FieldOrder({"Flags", "Type", "TargetName", "Comment", "LastWrittenLow", "LastWrittenHigh", "CredentialBlobSize",
            "CredentialBlob", "Persist", "AttributeCount", "Attributes", "TargetAlias", "UserName"})
    public static final class CREDENTIAL extends Structure {
        public int Flags, Type;
        public WString TargetName, Comment;
        public int LastWrittenLow, LastWrittenHigh; // FILETIME
        public int CredentialBlobSize;
        public Pointer CredentialBlob;
        public int Persist, AttributeCount;
        public Pointer Attributes;
        public WString TargetAlias, UserName;

        public CREDENTIAL() {}
        public CREDENTIAL(Pointer p) { super(p); read(); }
    }

    interface Advapi32 extends StdCallLibrary {
        boolean CredWriteW(CREDENTIAL credential, int flags);
        boolean CredReadW(WString target, int type, int flags, PointerByReference credential);
        boolean CredDeleteW(WString target, int type, int flags);
        void CredFree(Pointer buffer);
    }

    private static Advapi32 lib;

    private static synchronized Advapi32 lib() {
        if (lib == null) lib = Native.load("Advapi32", Advapi32.class, W32APIOptions.UNICODE_OPTIONS);
        return lib;
    }

    @Override public String name() { return "Windows Credential Manager"; }

    @Override public void write(String target, String secret) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        Memory blob = new Memory(Math.max(1, bytes.length));
        blob.write(0, bytes, 0, bytes.length);
        CREDENTIAL c = new CREDENTIAL();
        c.Type = CRED_TYPE_GENERIC;
        c.TargetName = new WString(target);
        c.Comment = new WString("CraftPhone sign-in (refresh token)");
        c.UserName = new WString("CraftPhone");
        c.CredentialBlobSize = bytes.length;
        c.CredentialBlob = blob;
        c.Persist = CRED_PERSIST_LOCAL_MACHINE;
        try {
            if (!lib().CredWriteW(c, 0)) throw new IllegalStateException("CredWrite failed (error " + Native.getLastError() + ")");
        } finally {
            blob.clear(); // don't leave the secret in freed native memory
        }
    }

    @Override public String read(String target) {
        PointerByReference out = new PointerByReference();
        if (!lib().CredReadW(new WString(target), CRED_TYPE_GENERIC, 0, out)) {
            int err = Native.getLastError();
            if (err == ERROR_NOT_FOUND) return null;
            throw new IllegalStateException("CredRead failed (error " + err + ")");
        }
        try {
            CREDENTIAL c = new CREDENTIAL(out.getValue());
            return c.CredentialBlobSize == 0 ? "" : new String(c.CredentialBlob.getByteArray(0, c.CredentialBlobSize), StandardCharsets.UTF_8);
        } finally {
            lib().CredFree(out.getValue());
        }
    }

    @Override public void delete(String target) {
        if (!lib().CredDeleteW(new WString(target), CRED_TYPE_GENERIC, 0)) {
            int err = Native.getLastError();
            if (err != ERROR_NOT_FOUND) throw new IllegalStateException("CredDelete failed (error " + err + ")");
        }
    }
}
