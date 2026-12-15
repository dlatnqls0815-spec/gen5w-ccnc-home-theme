package io.github.k8home;

import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.*;
import android.view.View;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.RemoteViews;
import org.json.JSONObject;

/** Blackr WidgetProtocol v1. Android 4.4 RemoteViews cannot contain a WebView.
 * Render the existing local panel offscreen, without adding any overlay window. */
public abstract class SplitWidget extends Service {
    private static final int SUBSCRIBE = 1, UNSUBSCRIBE = 2, FRAME = 3;
    // 1.0.35: stock 640x626 slot minus the host's 12px edges on all sides (upstream ratio, no PanelClock).
    // Frames travel as PNG files (SplitFrames).
    private static final int WIDTH = 616, HEIGHT = 602;
    // 1.0.36: match navbar.html day (#686765) / night (#1b1a1b) backgrounds.
    private static final int BG_DAY = 0xff686765, BG_NIGHT = 0xff1b1a1b;
    private static HandlerThread encoder;
    private Handler writer;
    private long frameSeq;
    final Handler ui = new Handler(Looper.getMainLooper());
    private Messenger client;
    private String token;
    private WebView panel;
    private Bitmap previous;
    private boolean demo;
    private boolean hostDark, currentDark, pageReady;
    private StockRoute route;
    private int layout, image;
    abstract String page();
    abstract void startData();
    abstract void stopData();
    String layoutName() { return "k8_split_widget"; }
    long pollIntervalMs() { return "weather".equals(page()) ? 1000 : 350; }
    boolean forceSend() { return false; }
    void onOpen() {}
    void onClose() {}
    void configure(RemoteViews views, int imageId) {}
    void beforeFrame() {}
    final boolean isDemo() { return demo; }

    private final StockRoute.Listener routeListener = new StockRoute.Listener() {
        @Override public void routeChanged(boolean important) {
            ui.post(new Runnable() {
                @Override public void run() { syncDayNight(); }
            });
        }
    };

    // KitKat Messenger enqueues on the binder thread. Check the caller there,
    // before the message is delivered to the main thread.
    private final Messenger incoming = new Messenger(new Handler(Looper.getMainLooper()) {
        @Override public boolean sendMessageAtTime(Message msg, long when) {
            int uid = Binder.getCallingUid();
            String[] callers = getPackageManager().getPackagesForUid(uid);
            if (callers != null) for (String name : callers) {
                if ("com.mobis.splitscreen.right".equals(name) || "kr.blackr.customsplit".equals(name)
                        || (EmuStock.on() && "io.github.k8widgettest".equals(name))) {
                    return super.sendMessageAtTime(msg, when);
                }
            }
            return false;
        }
        @Override public void handleMessage(Message msg) {
            Bundle b = msg.getData();
            String id = b.getString("instance");
            if (id == null || id.isEmpty()) return;
            if (msg.what == UNSUBSCRIBE && id.equals(token)) close();
            if (msg.what != SUBSCRIBE || msg.replyTo == null || b.getInt("version") != 1) return;
            close();
            client = msg.replyTo;
            token = id;
            demo = EmuStock.on() && b.getBoolean("k8_demo");
            open(!"light".equals(b.getString("theme")));
        }
    });

    private void open(final boolean darkFromHost) {
        layout = getResources().getIdentifier(layoutName(), "layout", getPackageName());
        image = getResources().getIdentifier("k8_split_image", "id", getPackageName());
        hostDark = darkFromHost;
        pageReady = false;
        int sn = demo ? -1 : StockRoute.peekNight(this);
        currentDark = sn >= 0 ? (sn == 1) : hostDark;
        if (!demo) {
            route = StockRoute.of(this);
            route.startPassive(routeListener);
        }
        onOpen();
        panel = new WebView(this);
        panel.setBackgroundColor(currentDark ? BG_NIGHT : BG_DAY);
        panel.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        panel.getSettings().setJavaScriptEnabled(true);
        panel.getSettings().setBlockNetworkLoads(true);
        panel.setInitialScale(100);
        panel.setVerticalScrollBarEnabled(false);
        panel.setHorizontalScrollBarEnabled(false);
        panel.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
        panel.layout(0, 0, WIDTH, HEIGHT);
        panel.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) { return true; }
            @Override public void onPageFinished(WebView v, String url) {
                if (v != panel || !url.startsWith("file:///android_asset/split_panel.html?")) return;
                pageReady = true;
                js("widget(" + quote(page()) + "," + currentDark + ")");
                if (!demo) startData();
                ui.postDelayed(draw, 180);
            }
        });
        panel.loadUrl("file:///android_asset/split_panel.html?widget=" + (demo ? "0" : "1"));
    }

    private void syncDayNight() {
        if (demo || route == null || panel == null) return;
        int n = route.snapshot().night;
        if (n < 0) return;
        boolean next = (n == 1);
        if (next == currentDark) return;
        currentDark = next;
        panel.setBackgroundColor(currentDark ? BG_NIGHT : BG_DAY);
        if (pageReady) {
            js("night(" + currentDark + ")");
            requestDraw(60);
        }
    }

    final void requestDraw(long delayMs) {
        if (client == null || !pageReady) return;
        ui.removeCallbacks(draw);
        ui.postDelayed(draw, delayMs);
    }

    static String quote(String s) {
        return JSONObject.quote(s).replace("\u2028","\\u2028").replace("\u2029","\\u2029");
    }
    final void js(String call) {
        if (panel != null) panel.evaluateJavascript("window.K8Split." + call, null);
    }
    private final Runnable draw = new Runnable() {
        @Override public void run() {
            if (client == null || panel == null) return;
            if (!SplitExtension.hasPanel() && !EmuStock.on()) { close(); return; }
            if (!demo) beforeFrame();
            // 1.0.36: PNG file transport (SplitFrames) supports full 24-bit ARGB_8888 so #686765/#1b1a1b match navbar.html exactly.
            Bitmap bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            panel.draw(canvas);
            if (!bitmap.sameAs(previous) || forceSend()) {
                if (previous != null) previous.recycle();
                previous = bitmap;
                send(bitmap.copy(Bitmap.Config.ARGB_8888, false));
            } else bitmap.recycle();
            ui.postDelayed(this, pollIntervalMs());
        }
    };
    /** Encode off the UI thread, then hand the URI to the host on the UI thread. */
    private void send(final Bitmap frame) {
        if (writer == null) {
            synchronized (SplitWidget.class) {
                if (encoder == null) { encoder = new HandlerThread("k8-split-frames"); encoder.start(); }
            }
            writer = new Handler(encoder.getLooper());
        }
        final String page = page();
        final String sent = token;
        writer.removeCallbacksAndMessages(null);
        writer.post(new Runnable() {
            @Override public void run() {
                boolean ok = false;
                java.io.File out = SplitFrames.file(getCacheDir(), page), tmp = new java.io.File(out.getPath() + ".tmp");
                try (java.io.FileOutputStream s = new java.io.FileOutputStream(tmp)) {
                    ok = frame.compress(Bitmap.CompressFormat.PNG, 100, s);
                } catch (java.io.IOException e) {
                    ok = false;
                } finally { frame.recycle(); }
                if (ok) ok = tmp.renameTo(out);
                if (!ok) return;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (client == null || sent == null || !sent.equals(token)) return;
                        RemoteViews views = new RemoteViews(getPackageName(), layout);
                        views.setImageViewUri(image, SplitFrames.uri(page, ++frameSeq));
                        configure(views, image);
                        Message msg = Message.obtain(null, FRAME);
                        Bundle data = new Bundle();
                        data.putString("instance", token);
                        data.putInt("version", 1);
                        data.putParcelable("remote_views", views);
                        msg.setData(data);
                        try { client.send(msg); }
                        catch (RemoteException e) { close(); }
                    }
                });
            }
        });
    }
    private void close() {
        if (client == null) return;
        client = null;
        token = null;
        pageReady = false;
        if (route != null) {
            route.stopPassive(routeListener);
            route = null;
        }
        if (!demo) stopData();
        onClose();
        ui.removeCallbacksAndMessages(null);
        if (writer != null) writer.removeCallbacksAndMessages(null);
        WebView old = panel;
        panel = null;
        if (previous != null) previous.recycle();
        previous = null;
        if (old != null) old.destroy();
    }
    @Override public IBinder onBind(Intent intent) {
        return SplitExtension.hasPanel() || EmuStock.on() ? incoming.getBinder() : null;
    }
    @Override public boolean onUnbind(Intent intent) { close(); return false; }
    @Override public void onDestroy() { close(); super.onDestroy(); }
}
