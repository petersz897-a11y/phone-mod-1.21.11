package dev.craftphone.os;

/** appId says which app opens when the notification is clicked; target is app-specific (e.g. a conversation id). */
public record Notification(long id, String appId, String title, String body, long time, String target) {}
