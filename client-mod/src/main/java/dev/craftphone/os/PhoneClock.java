package dev.craftphone.os;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Every time of day the phone shows, in the player's choice of a 24-hour or 12-hour clock. */
public final class PhoneClock {
    private PhoneClock() {}

    private static final Map<String, DateTimeFormatter> FORMATS = new ConcurrentHashMap<>();

    public static String time(TemporalAccessor t) { return format("HH:mm", t); }

    /** For the status bar, where AM or PM has no room beside the camera. */
    public static String bare(TemporalAccessor t) { return time(t).split(" ")[0]; }

    /** The pattern is written for 24 hours: "d MMM HH:mm" gives "3 Jan 21:05" or "3 Jan 9:05 PM". */
    public static String format(String pattern, TemporalAccessor t) { return format(pattern, t, PhoneOS.get().settings().clock12h); }

    public static String format(String pattern, long millis) { return format(pattern, Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())); }

    static String format(String pattern, TemporalAccessor t, boolean twelve) {
        String p = twelve ? pattern.replaceFirst("HH(:mm(:ss)?)", "h$1 a") : pattern;
        return FORMATS.computeIfAbsent(p, k -> DateTimeFormatter.ofPattern(k, Locale.ENGLISH)).format(t);
    }
}
