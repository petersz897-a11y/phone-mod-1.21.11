package dev.craftphone.browser;

/** One browser tab as Minecraft sees it. Updated from helper events on the client thread. */
public final class WebTab {
    public final int id;
    public final boolean privateTab;
    public String url, title = "";
    public boolean loading, canBack, canForward;
    /** Set when the page's renderer process died ("PROCESS_CRASHED", "PROCESS_WAS_KILLED", ...); cleared on reload. */
    public String crashed;
    /** Last main-frame load error, e.g. "ERR_NAME_NOT_RESOLVED"; cleared when a new load starts. */
    public String error;
    public double zoom;
    /** The page asks for a password (or is a known sign-in page): the app keeps a system-browser button visible. */
    public boolean signIn;
    /** Whether the tab exists in the helper right now; suspended tabs are recreated from {@link #url} when shown. */
    boolean live;
    int viewW, viewH;

    WebTab(int id, String url, boolean privateTab) { this.id = id; this.url = url; this.privateTab = privateTab; }

    public boolean live() { return live; }
    public int viewW() { return viewW; }
    public int viewH() { return viewH; }

    public String label() { return title == null || title.isBlank() ? url : title; }
}
