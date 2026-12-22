package dev.craftphone.voice;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PushToTalkTest {
    @Test void holdModeFollowsTheKey() {
        PushToTalk.Latch l = new PushToTalk.Latch();
        assertFalse(l.update(false, false, false));
        assertTrue(l.update(false, true, false));
        assertTrue(l.update(false, true, false));
        assertFalse(l.update(false, false, false), "release stops at once");
    }

    @Test void toggleModeFlipsOnPress() {
        PushToTalk.Latch l = new PushToTalk.Latch();
        assertTrue(l.update(true, true, false), "first press turns on");
        assertTrue(l.update(true, true, false), "holding doesn't flip again");
        assertTrue(l.update(true, false, false), "stays on after release");
        assertFalse(l.update(true, true, false), "second press turns off");
        assertFalse(l.update(true, false, false));
        l.update(true, true, false);
        l.reset();
        assertFalse(l.update(true, false, false), "reset (push-to-talk switched off) ends talking");
    }

    @Test void tapsShorterThanATickCount() {
        PushToTalk.Latch l = new PushToTalk.Latch();
        assertTrue(l.update(true, false, true), "toggle: a tap released before the tick still toggles on");
        assertTrue(l.update(true, false, false));
        assertFalse(l.update(true, true, true), "press seen both as event and as held: counted once");
        PushToTalk.Latch h = new PushToTalk.Latch();
        assertTrue(h.update(false, false, true), "hold: a tap talks for one tick");
        assertFalse(h.update(false, false, false));
    }

    @Test void micStates() {
        assertEquals(PushToTalk.MicState.UNAVAILABLE, PushToTalk.micState(false, false, true));
        assertEquals(PushToTalk.MicState.MUTED, PushToTalk.micState(true, true, false));
        assertEquals(PushToTalk.MicState.TALKING, PushToTalk.micState(true, false, true));
        assertEquals(PushToTalk.MicState.IDLE, PushToTalk.micState(true, false, false));
    }

    @Test void recognisesSimpleVoiceChatPushToTalkNames() {
        assertTrue(PushToTalk.looksLikeSvcPushToTalk("key.push_to_talk"));
        assertTrue(PushToTalk.looksLikeSvcPushToTalk("key.voicechat.push_to_talk"));
        assertFalse(PushToTalk.looksLikeSvcPushToTalk("key.voice_chat_settings"));
        assertFalse(PushToTalk.looksLikeSvcPushToTalk("key.jump"));
    }
}
