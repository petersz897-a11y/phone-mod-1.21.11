package dev.craftphone.os;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PhoneClockTest {
    private static String both(String pattern, int hour, int minute) {
        LocalDateTime t = LocalDateTime.of(2027, 1, 3, hour, minute, 9);
        return PhoneClock.format(pattern, t, false) + " | " + PhoneClock.format(pattern, t, true);
    }

    @Test
    void theSameTimeOnBothClocks() {
        assertEquals("21:05 | 9:05 PM", both("HH:mm", 21, 5));
        assertEquals("00:30 | 12:30 AM", both("HH:mm", 0, 30));
        assertEquals("12:00 | 12:00 PM", both("HH:mm", 12, 0));
        assertEquals("09:41:09 | 9:41:09 AM", both("HH:mm:ss", 9, 41));
        assertEquals("3 Jan 13:07 | 3 Jan 1:07 PM", both("d MMM HH:mm", 13, 7));
    }
}
