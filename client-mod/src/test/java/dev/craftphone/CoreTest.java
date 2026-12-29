package dev.craftphone;

import dev.craftphone.integrations.ExternalLinks;
import dev.craftphone.os.NotificationCenter;
import dev.craftphone.os.PinHasher;
import dev.craftphone.ui.TextInput;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CoreTest {
    @Test void pinHashing() {
        String salt = PinHasher.newSalt();
        String hash = PinHasher.hash("1234", salt);
        assertTrue(PinHasher.matches("1234", salt, hash));
        assertFalse(PinHasher.matches("1235", salt, hash));
        assertNotEquals(hash, PinHasher.hash("1234", PinHasher.newSalt()), "salt must change the hash");
        assertTrue(PinHasher.validPin("0000"));
        assertFalse(PinHasher.validPin("12a4"));
        assertFalse(PinHasher.validPin("123"));
    }

    @Test void linkResolution() {
        String g = "https://www.google.com/search?q={q}";
        assertEquals("https://minecraft.net", ExternalLinks.resolve("minecraft.net", g));
        assertEquals("https://example.com/a?b=1", ExternalLinks.resolve("https://example.com/a?b=1", g));
        assertEquals("https://www.google.com/search?q=how+to+craft", ExternalLinks.resolve("how to craft", g));
        assertTrue(ExternalLinks.resolve("file:///C:/Windows", g).startsWith("https://www.google.com/"), "local files must never resolve as links");
        assertNull(ExternalLinks.resolve("   ", g));
    }

    @Test void textInputEditing() {
        TextInput t = new TextInput(10, false);
        t.insert("hello\nworld!!");
        assertEquals("helloworld", t.get(), "newlines dropped in single-line, length capped");
        TextInput m = new TextInput(100, true);
        m.insert("a\nb");
        assertEquals("a\nb", m.get());
        assertEquals("*****", new TextInput(10, false).masked(true).insertAndGetDisplay("12345"));
    }

    @Test void notificationsAreBoundedAndMutable() {
        NotificationCenter c = new NotificationCenter();
        for (int i = 0; i < 150; i++) c.post("messages", "t" + i, "b", null);
        assertEquals(100, c.all().size());
        assertEquals(100, c.unreadCount());
        c.markAppRead("messages");
        assertEquals(0, c.unreadCount());
        c.setMuted("gifts", true);
        assertNull(c.post("gifts", "x", "y", null));
    }

    @Test void wrongPinsMakeYouWaitLongerEachTime() {
        var guard = new dev.craftphone.os.PinGuard();
        for (int i = 0; i < 4; i++) guard.wrong(1000);
        assertFalse(guard.waiting(1000), "four slips are free");
        guard.wrong(1000);
        assertTrue(guard.waiting(30_999));
        assertEquals(30, guard.secondsLeft(1000));
        assertFalse(guard.waiting(31_000));
        guard.wrong(31_000);
        assertTrue(guard.waiting(90_999), "the sixth costs a minute");
        guard.right();
        assertFalse(guard.waiting(31_000));
    }
}
