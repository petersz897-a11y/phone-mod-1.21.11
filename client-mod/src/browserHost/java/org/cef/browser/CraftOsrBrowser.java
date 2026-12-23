package org.cef.browser;

import org.cef.CefClient;
import org.cef.callback.CefDragData;
import org.cef.handler.CefRenderHandler;
import org.cef.handler.CefScreenInfo;

import java.awt.Component;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Off-screen (windowless) Chromium browser without any window toolkit: frames go to {@link Painter}, input comes in as
 * AWT event objects (the form JCEF's native side reads). Lives in org.cef.browser because CefBrowser_N is package-private.
 */
public final class CraftOsrBrowser extends CefBrowser_N implements CefRenderHandler {
    /** Receives every paint. Called on CEF's UI thread; the buffer is BGRA and only valid during the call. */
    public interface Painter { void paint(CraftOsrBrowser b, boolean popup, ByteBuffer bgra, int w, int h); }

    private final Rectangle view = new Rectangle(0, 0, 1, 1);
    private final Rectangle popupRect = new Rectangle();
    private volatile boolean popupShown;
    private final Painter painter;
    private final Component component = new Component() {
        @Override public int getWidth() { return view.width; }
        @Override public int getHeight() { return view.height; }
    };

    public CraftOsrBrowser(CefClient client, String url, CefRequestContext context, int w, int h, Painter painter) {
        super(client, url, context, null, null, null);
        this.painter = painter;
        view.setSize(Math.max(1, w), Math.max(1, h));
    }

    @Override public void createImmediately() {
        if (getNativeRef("CefBrowser") == 0) createBrowser(getClient(), 0, getUrl(), true, false, null, getRequestContext());
    }

    public Component component() { return component; }
    public Rectangle popupRect() { return popupRect; }
    public boolean popupShown() { return popupShown; }

    public void resize(int w, int h) { view.setSize(Math.max(1, w), Math.max(1, h)); wasResized(view.width, view.height); }
    public void repaint() { invalidate(); }
    public void key(KeyEvent e) { sendKeyEvent(e); }
    public void mouse(MouseEvent e) { sendMouseEvent(e); }
    public void wheel(MouseWheelEvent e) { sendMouseWheelEvent(e); }

    @Override public Component getUIComponent() { return component; }
    @Override public CefRenderHandler getRenderHandler() { return this; }
    @Override protected CefBrowser_N createDevToolsBrowser(CefClient c, String u, CefRequestContext r, CefBrowser_N p, Point at) { return null; }
    @Override public CompletableFuture<BufferedImage> createScreenshot(boolean nativeResolution) { return CompletableFuture.failedFuture(new UnsupportedOperationException()); }

    @Override public Rectangle getViewRect(CefBrowser b) { return view; }
    @Override public boolean getScreenInfo(CefBrowser b, CefScreenInfo info) { info.Set(1.0, 32, 8, false, view.getBounds(), view.getBounds()); return true; }
    @Override public Point getScreenPoint(CefBrowser b, Point p) { return new Point(p); }
    @Override public void onPopupShow(CefBrowser b, boolean show) { popupShown = show; if (!show) invalidate(); }
    @Override public void onPopupSize(CefBrowser b, Rectangle size) { popupRect.setBounds(size); }
    @Override public void onPaint(CefBrowser b, boolean popup, Rectangle[] dirty, ByteBuffer buffer, int w, int h) { painter.paint(this, popup, buffer, w, h); }
    @Override public void addOnPaintListener(Consumer<CefPaintEvent> l) {}
    @Override public void setOnPaintListener(Consumer<CefPaintEvent> l) {}
    @Override public void removeOnPaintListener(Consumer<CefPaintEvent> l) {}
    @Override public boolean onCursorChange(CefBrowser b, int cursor) { return true; }
    @Override public boolean startDragging(CefBrowser b, CefDragData d, int mask, int x, int y) { return false; }
    @Override public void updateDragCursor(CefBrowser b, int op) {}
}
