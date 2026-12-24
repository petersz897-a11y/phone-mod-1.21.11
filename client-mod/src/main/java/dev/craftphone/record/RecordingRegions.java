package dev.craftphone.record;

import dev.craftphone.render.LiveScreen;
import dev.craftphone.ui.Rect;

import java.util.ArrayList;
import java.util.List;

/**
 * Where things are on screen, reported by the UI while it draws, so recordings can crop to them or black them out.
 * Rectangles are GUI coordinates of the surface they were drawn on: the game window, or the 3D phone's live screen
 * texture (when drawn during {@link LiveScreen#isRendering()}).
 */
public final class RecordingRegions {
    public enum Surface { WINDOW, LIVE_SCREEN }
    public enum Kind { NOTIFICATION, SELF_VIEW }
    public record Mark(Kind kind, Surface surface, Rect rect, long at) {}

    private static final long MARK_MS = 250; // a mark covers a little longer than it was drawn: errs on the private side
    private static final List<Mark> marks = new ArrayList<>();
    private static volatile Rect phone2d, callOverride;
    private static volatile Surface callOverrideSurface = Surface.WINDOW;
    private static volatile boolean hideMessages;

    private RecordingRegions() {}

    /** The flat 2D phone's screen rectangle this frame (window GUI coordinates); null when not shown. */
    public static void phone2d(Rect r) { phone2d = r; }
    public static Rect phone2d() { return phone2d; }

    /**
     * For a video-call UI that isn't {@code VideoCallView}, or for tests: the rectangle to record in "Video call only"
     * mode. Clear it with null. Without it, {@code VideoCallView.lastVideoRect()} is used.
     */
    public static void setCallRect(Rect guiRect, Surface surface) { callOverride = guiRect; callOverrideSurface = surface; }
    public static Rect callOverride() { return callOverride; }
    public static Surface callOverrideSurface() { return callOverrideSurface; }

    /** Records a sensitive area drawn this frame (toast, camera self view). */
    public static void mark(Kind kind, Rect r) {
        Surface s = LiveScreen.isRendering() ? Surface.LIVE_SCREEN : Surface.WINDOW;
        long now = System.currentTimeMillis();
        synchronized (marks) {
            marks.removeIf(m -> now - m.at() > MARK_MS);
            if (marks.size() < 64) marks.add(new Mark(kind, s, r, now));
        }
    }

    public static List<Mark> marks() {
        long now = System.currentTimeMillis();
        synchronized (marks) {
            marks.removeIf(m -> now - m.at() > MARK_MS);
            return List.copyOf(marks);
        }
    }

    /** While true, message text and notification bodies are replaced on screen (privacy option of a running recording). */
    public static boolean hideMessages() { return hideMessages; }
    /** Message or notification text as it may be shown now. Everything that draws such text goes through here. */
    public static String message(String text) { return hideMessages ? "(hidden while recording)" : text; }
    static void setHideMessages(boolean on) { hideMessages = on; }
}
