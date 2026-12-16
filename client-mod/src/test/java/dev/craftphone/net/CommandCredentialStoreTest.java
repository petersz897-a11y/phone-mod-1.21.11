package dev.craftphone.net;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CommandCredentialStoreTest {
    private final List<List<String>> commands = new ArrayList<>();
    private final List<String> inputs = new ArrayList<>();

    private CommandCredentialStore.Runner runner(int exit, String out) {
        return (cmd, stdin) -> { commands.add(cmd); inputs.add(stdin); return new CommandCredentialStore.Result(exit, out); };
    }

    @Test void secretToolGetsTheSecretOnStdinNeverAsAnArgument() throws Exception {
        CommandCredentialStore.SecretTool s = new CommandCredentialStore.SecretTool(runner(0, "s3cret\n"));
        s.write("CraftPhone/http://host", "s3cret");
        assertEquals("secret-tool", commands.get(0).get(0));
        assertFalse(String.join(" ", commands.get(0)).contains("s3cret"));
        assertEquals("s3cret", inputs.get(0));
        assertEquals("s3cret", s.read("CraftPhone/http://host"));
    }

    @Test void keychainAddsThroughInteractiveStdin() throws Exception {
        CommandCredentialStore.MacKeychain k = new CommandCredentialStore.MacKeychain(runner(0, "tok\n"));
        k.write("CraftPhone/http://host:8080", "tok");
        assertEquals(List.of("security", "-i"), commands.get(0));
        assertTrue(inputs.get(0).contains("-w tok"));
        assertEquals("tok", k.read("CraftPhone/http://host:8080"));
        assertFalse(String.join(" ", commands.get(1)).contains("tok "), "read does not pass the secret");
    }

    @Test void refusesSecretsThatCouldBreakTheCommand() {
        CommandCredentialStore.MacKeychain k = new CommandCredentialStore.MacKeychain(runner(0, ""));
        assertThrows(IllegalArgumentException.class, () -> k.write("t", "a b\nshutdown"));
    }

    @Test void missingItemsReadAsNull() throws Exception {
        assertNull(new CommandCredentialStore.MacKeychain(runner(44, "")).read("t"));
        assertNull(new CommandCredentialStore.SecretTool(runner(1, "")).read("t"));
    }
}
