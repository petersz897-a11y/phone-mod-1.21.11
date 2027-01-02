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
    /** A game from the App Store: not one of the browser's pages. */
    public boolean game;
    /** It was told that nobody is looking. */
    boolean paused;
    /** Show the desktop version of sites. */
    public boolean desktop;
    /** The site ("https://discord.com") the player allowed to use the microphone in this session, or null. */
    public String microphone;
    /** A window the page opened itself, waiting to be taken over as this tab. */
    String adopt;
    /** Whether the tab exists in the helper right now; suspended tabs are recreated from {@link #url} when shown. */
    boolean live;
    int viewW, viewH;
    boolean touch;

    WebTab(int id, String url, boolean privateTab) { this.id = id; this.url = url; this.privateTab = privateTab; }

    public boolean live() { return live; }
    public int viewW() { return viewW; }
    public int viewH() { return viewH; }

    public String label() { return title == null || title.isBlank() ? url : title; }
}
