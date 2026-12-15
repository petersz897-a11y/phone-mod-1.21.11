package dev.craftphone.app;

import java.util.function.Supplier;

/** Static description of an app; the factory builds the instance on first launch. */
public record AppInfo(String id, String name, String glyph, int color, PhoneApp.Category category,
                      String requirement, Supplier<PhoneApp> factory) {
    /** requirement: null = works offline; otherwise a short note shown in the app library (e.g. "Account"). */
}
