package dev.craftphone.e2ee;

import dev.craftphone.net.CredentialStore;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Lets the live leak check know this device's real keys, so it can look for them where they must not be. */
public final class E2eeSecrets {
    private E2eeSecrets() {}

    public static CompletableFuture<List<byte[]>> of(E2ee e, long conversation, long call) {
        return e.callKeys(conversation, call).thenApply(k -> { // completes on the encryption thread, where the state may be read
            List<byte[]> out = new ArrayList<>();
            out.add(k.audioKey.clone());
            out.add(e.state.device.signaturePrivate().clone());
            for (MlsKeys.Package p : e.state.packages) { out.add(p.initPrivate().clone()); out.add(p.leafPrivate().clone()); }
            out.add(e.state.lastResort.initPrivate().clone());
            try { out.add(Base64.getUrlDecoder().decode(CredentialStore.forThisSystem().read(e.target))); }
            catch (Exception x) { throw new IllegalStateException(x); }
            return out;
        });
    }

    /** Removes a test account's key from the real credential store, so test runs leave nothing behind. */
    public static CompletableFuture<Void> forget(E2ee e) {
        try { CredentialStore.forThisSystem().delete(e.target); }
        catch (Exception x) { return CompletableFuture.failedFuture(x); }
        return CompletableFuture.completedFuture(null);
    }
}
