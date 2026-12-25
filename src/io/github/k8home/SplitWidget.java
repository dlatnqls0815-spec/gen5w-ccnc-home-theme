package io.github.k8home;

import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.*;
import android.view.View;
import android.webkit.ValueCallback;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.RemoteViews;
import org.json.JSONObject;

/** Blackr WidgetProtocol v1. Android 4.4 RemoteViews cannot contain a WebView.
 * Render the existing local panel offscreen, without adding any overlay window. */
public abstract class SplitWidget extends Service {
    private static final int SUBSCRIBE = 1, UNSUBSCRIBE = 2, FRAME = 3;
    // 1.0.35: stock 640x626 slot minus the host's 12px edges on all sides (616x602).
    // 1.0.87/1.0.94: HMG 공조바(76px) = 540x602, 우리 공조바(94px) = 522x602 1:1 동적 대응.
    private static final int WIDTH = 616, WIDTH_HMG = 540, WIDTH_NARROW = 522, HEIGHT = 602;
    // 1.0.36: match navbar.html day (#686765) / night (#1b1a1b) backgrounds.
    private static final int BG_DAY = 0xff686765, BG_NIGHT = 0xff1b1a1b;
    // 1.0.91: 위젯 전환 버벅임 최적화 — WebView 재사용 풀 + 마지막 프레임 즉시 송출 + Canvas 재사용.
    private static final class WarmPanel {
        final WebView web;
        final boolean demo;
        int width;
        String lastPage;
        WarmPanel(WebView web, boolean demo, int width, String lastPage) {
            this.web = web;
            this.demo = demo;
            this.width = width;
            this.lastPage = lastPage;
        }
    }
    private static final java.util.ArrayDeque<WarmPanel> warmPool = new java.util.ArrayDeque<WarmPanel>(1);
    private static final Handler warmUi = new Handler(Looper.getMainLooper());
    private static final long WARM_IDLE_MS = 120_000L;
    private static final Runnable warmCleanup = new Runnable() {
        @Override public void run() {
            while (!warmPool.isEmpty()) {
                WarmPanel wp = warmPool.removeFirst();
                try { wp.web.destroy(); } catch (RuntimeException ignored) { }
            }
        }
    };

    static void trimWarmPool(int level) {
        if (level < android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                && level != android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) return;
        warmUi.removeCallbacks(warmCleanup);
        warmUi.post(warmCleanup);
    }
    private static final java.util.HashMap<String, String> lastFrameMeta = new java.util.HashMap<String, String>();

    private static HandlerThread encoder;
    private Handler writer;
    private long frameSeq;
    final Handler ui = new Handler(Looper.getMainLooper());
    private Messenger client;
    private String token;
    private WebView panel;
    private Bitmap previous;
    private final Canvas drawCanvas = new Canvas();
    private final Canvas copyCanvas = new Canvas();
    private final java.util.ArrayDeque<Bitmap> pool = new java.util.ArrayDeque<Bitmap>(3);
    private final Object sendLock = new Object();
    private Bitmap pendingFrame;
    private String pendingToken;
    private boolean closed = true;
    private boolean demo;
    private boolean narrowCard;
    private int cardWidth = WIDTH;
    private boolean hostDark, currentDark, pageReady, panelReadyForDraw;
    private StockRoute route;
    private int layout, image;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener prefsChanged =
        new android.content.SharedPreferences.OnSharedPreferenceChangeListener() {
            @Override public void onSharedPreferenceChanged(android.content.SharedPreferences prefs, String key) {
                ui.post(new Runnable() { @Override public void run() { syncCardGeometry(); } });
            }
        };
    // 1.0.43: 그림 비용에 맞춘 자동 간격. 그림(panel.draw)은 홈·하단바와 같은 UI 스레드에서 돌므로
    // 그 시간의 4배보다 자주 그리지 않는다(UI 스레드를 25% 넘게 쓰지 않게). PNG 압축도 밀리지 않게 맞춘다.
    // js() 는 비동기라 바로 다음 그림엔 아직 안 들어갈 수 있다 → 바뀐 뒤 3번은 그린다.
    private int dirty = 3;
    private float drawMs = -1, encodeMs = -1;
    private long statAt, statFrames, statSkips;
    abstract String page();
    abstract void startData();
    abstract void stopData();
    String layoutName() { return "k8_split_widget"; }
    // 1.0.87/1.0.94: 좁은 카드(우리 공조바 94px → 522, HMG 공조바 76px → 540) 1:1 틀 선택.
    String narrowLayoutName() { return "k8_split_widget_narrow"; }
    String hmgLayoutName() { return narrowLayoutName(); }
    private String layoutNameForWidth(int w) {
        if (w <= WIDTH_NARROW) return narrowLayoutName();
        if (w < WIDTH) return hmgLayoutName();
        return layoutName();
    }
    private int resolveCardWidth() {
        int rail = ThemePrefs.sideClimateRailRef(this);
        return rail > 0 ? Math.max(WIDTH_NARROW, WIDTH - rail) : WIDTH;
    }
    long pollIntervalMs() { return "weather".equals(page()) ? 1000 : 350; }
    boolean forceSend() { return false; }
    /** 1.0.43: true 면 js()·밤낮 변경이 없을 때 그림을 다시 그리지 않는다(CSS 애니메이션이 없는 화면만). */
    boolean drawOnlyWhenChanged() { return false; }
    /** 1.0.48/1.0.49: true 면 불투명 배경 위젯을 RGB_565 + JPEG(q=90)으로 압축해 그림·인코딩·호스트 디코딩 지연을 대폭 줄인다. */
    boolean useJpeg() { return false; }
    /** 1.0.91: true 면 같은 크기·주야간·형식의 직전 캐시 프레임을 open() 직후 0ms 로 먼저 송출한다. */
    boolean allowInstantCache() { return false; }
    private String frameMeta() {
        return cardWidth + ":" + currentDark + ":" + useJpeg() + ":" + demo;
    }
    private void sendCachedFrameIfReady() {
        if (!allowInstantCache() || client == null || token == null) return;
        String meta = frameMeta();
        if (!meta.equals(lastFrameMeta.get(page()))) return;
        java.io.File f = SplitFrames.file(getCacheDir(), page());
        if (!f.isFile() || f.length() <= 0) return;
        deliverFrame(token, useJpeg());
    }
    private void deliverFrame(String sent, boolean jpeg) {
        if (client == null || sent == null || !sent.equals(token)) return;
        RemoteViews views = new RemoteViews(getPackageName(), layout);
        views.setImageViewUri(image, SplitFrames.uri(page(), ++frameSeq, jpeg));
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
    void onOpen() {}
    void onClose() {}
    void configure(RemoteViews views, int imageId) {}
    void beforeFrame() {}
    final boolean isDemo() { return demo; }
    /** 페이지가 다 떠서 js() 가 실제로 들어가는지. */
    final boolean jsReady() { return panel != null && pageReady; }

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
            int hostWidth;
            if (EmuStock.on() && b.containsKey("k8_card_width")) {
                hostWidth = Math.max(WIDTH_NARROW, Math.min(WIDTH, b.getInt("k8_card_width")));
            } else if (EmuStock.on() && b.containsKey("k8_narrow")) {
                hostWidth = b.getBoolean("k8_narrow") ? WIDTH_NARROW : WIDTH;
            } else {
                hostWidth = resolveCardWidth();
            }
            open(!"light".equals(b.getString("theme")), hostWidth);
        }
    });

    private void open(final boolean darkFromHost, final int width) {
        cardWidth = width;
        narrowCard = width < WIDTH;
        layout = getResources().getIdentifier(layoutNameForWidth(cardWidth), "layout", getPackageName());
        image = getResources().getIdentifier("k8_split_image", "id", getPackageName());
        ThemePrefs.of(this).registerOnSharedPreferenceChangeListener(prefsChanged);
        hostDark = darkFromHost;
        pageReady = false;
        panelReadyForDraw = false;
        synchronized (pool) { closed = false; }
        dirty = 3;
        int sn = demo ? -1 : StockRoute.peekNight(this);
        currentDark = sn >= 0 ? (sn == 1) : hostDark;
        if (!demo) {
            route = StockRoute.of(this);
            route.startPassive(routeListener);
        }
        onOpen();
        sendCachedFrameIfReady();
        warmUi.removeCallbacks(warmCleanup);
        WarmPanel warm = takeWarmPanel(demo);
        if (warm != null) {
            panel = warm.web;
            panel.setBackgroundColor(currentDark ? BG_NIGHT : BG_DAY);
            if (warm.width != cardWidth) {
                panel.measure(View.MeasureSpec.makeMeasureSpec(cardWidth, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
                panel.layout(0, 0, cardWidth, HEIGHT);
            }
            final boolean samePage = page().equals(warm.lastPage);
            pageReady = true;
            panelReadyForDraw = samePage;
            panel.evaluateJavascript("window.K8Split.fitSize&&window.K8Split.fitSize(" + cardWidth + "," + HEIGHT + ");window.K8Split.widget(" + quote(page()) + "," + currentDark + ")",
                    new ValueCallback<String>() {
                        @Override public void onReceiveValue(String value) {
                            if (client == null || panel == null) return;
                            panelReadyForDraw = true;
                            dirty = Math.max(dirty, 3);
                            requestDraw(samePage ? 30 : 80);
                        }
                    });
            if (!demo) startData();
            return;
        }
        panel = new WebView(getApplicationContext());
        panel.setBackgroundColor(currentDark ? BG_NIGHT : BG_DAY);
        panel.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        panel.getSettings().setJavaScriptEnabled(true);
        panel.getSettings().setBlockNetworkLoads(true);
        panel.setInitialScale(100);
        panel.setVerticalScrollBarEnabled(false);
        panel.setHorizontalScrollBarEnabled(false);
        panel.measure(View.MeasureSpec.makeMeasureSpec(cardWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
        panel.layout(0, 0, cardWidth, HEIGHT);
        panel.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) { return true; }
            @Override public void onPageFinished(WebView v, String url) {
                if (v != panel || !url.startsWith("file:///android_asset/split_panel.html?")) return;
                pageReady = true;
                panelReadyForDraw = true;
                js("fitSize(" + cardWidth + "," + HEIGHT + ")");
                js("widget(" + quote(page()) + "," + currentDark + ")");
                if (!demo) startData();
                ui.postDelayed(draw, 90);
            }
        });
        panel.loadUrl("file:///android_asset/split_panel.html?widget=" + (demo ? "0" : "1"));
    }

    private static WarmPanel takeWarmPanel(boolean wantDemo) {
        java.util.Iterator<WarmPanel> it = warmPool.iterator();
        while (it.hasNext()) {
            WarmPanel wp = it.next();
            if (wp.demo == wantDemo) {
                it.remove();
                return wp;
            }
        }
        return null;
    }

    private static void parkWarmPanel(WebView w, boolean isDemo, int width, String lastPage) {
        if (w == null) return;
        try {
            w.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView v, String u) { return true; }
            });
            w.evaluateJavascript("window.K8Split&&window.K8Split.widgetIdle&&window.K8Split.widgetIdle()", null);
        } catch (RuntimeException ignored) { }
        while (warmPool.size() >= 1) {
            WarmPanel old = warmPool.removeFirst();
            try { old.web.destroy(); } catch (RuntimeException ignored) { }
        }
        warmPool.addLast(new WarmPanel(w, isDemo, width, lastPage));
        warmUi.removeCallbacks(warmCleanup);
        warmUi.postDelayed(warmCleanup, WARM_IDLE_MS);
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
        return WebJs.quote(s);
    }
    private void syncCardGeometry() {
        if (panel == null || client == null) return;
        int nextW = resolveCardWidth();
        boolean nextNarrow = nextW < WIDTH;
        if (nextW == cardWidth && nextNarrow == narrowCard) return;
        narrowCard = nextNarrow;
        cardWidth = nextW;
        layout = getResources().getIdentifier(layoutNameForWidth(cardWidth), "layout", getPackageName());
        panel.measure(View.MeasureSpec.makeMeasureSpec(cardWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
        panel.layout(0, 0, cardWidth, HEIGHT);
        synchronized (pool) {
            while (!pool.isEmpty()) {
                Bitmap b = pool.removeFirst();
                if (!b.isRecycled()) b.recycle();
            }
        }
        if (previous != null && !previous.isRecycled()) previous.recycle();
        previous = null;
        dirty = 3;
        if (pageReady) {
            panel.evaluateJavascript("window.K8Split&&window.K8Split.fitSize?window.K8Split.fitSize(" + cardWidth + "," + HEIGHT + "):window.dispatchEvent(new Event('resize'))", null);
            requestDraw(80);
        }
    }

    private Bitmap obtainBuffer(Bitmap.Config cfg) {
        int w = cardWidth;
        synchronized (pool) {
            while (!pool.isEmpty()) {
                Bitmap b = pool.removeFirst();
                if (!b.isRecycled() && b.getConfig() == cfg && b.getWidth() == w && b.getHeight() == HEIGHT) {
                    return b;
                }
                if (!b.isRecycled()) b.recycle();
            }
        }
        return Bitmap.createBitmap(w, HEIGHT, cfg);
    }

    private void releaseBuffer(Bitmap b) {
        if (b == null || b.isRecycled()) return;
        synchronized (pool) {
            if (!closed && pool.size() < 3) {
                pool.addLast(b);
                return;
            }
        }
        b.recycle();
    }

    final void js(String call) {
        if (panel == null) return;
        dirty = 3;
        panel.evaluateJavascript("window.K8Split." + call, new ValueCallback<String>() {
            @Override public void onReceiveValue(String value) {
                if (client != null && pageReady && panelReadyForDraw && drawOnlyWhenChanged()) {
                    dirty = Math.max(dirty, 3);
                    requestDraw(35);
                }
            }
        });
    }
    private final Runnable draw = new Runnable() {
        @Override public void run() {
            if (client == null || panel == null || !panelReadyForDraw) return;
            if (!SplitExtension.hasPanel() && !EmuStock.on()) { close(); return; }
            if (!demo) beforeFrame();
            boolean force = forceSend();
            if (drawOnlyWhenChanged() && dirty <= 0 && !force && previous != null) {
                statSkips++;
                ui.postDelayed(this, nextDelay());
                return;
            }
            if (dirty > 0) dirty--;
            long t0 = SystemClock.uptimeMillis();
            // 1.0.49: JPEG 위젯은 RGB_565 풀링 버퍼(740KB, 할당·GC 0)로 그림·비교 비용을 절반으로 줄인다.
            Bitmap.Config cfg = useJpeg() ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888;
            Bitmap bitmap = obtainBuffer(cfg);
            drawCanvas.setBitmap(bitmap);
            panel.draw(drawCanvas);
            drawCanvas.setBitmap(null);
            boolean changed = !bitmap.sameAs(previous);
            if (changed || force) {
                Bitmap sendBuf = obtainBuffer(cfg);
                copyCanvas.setBitmap(sendBuf);
                copyCanvas.drawBitmap(bitmap, 0, 0, null);
                copyCanvas.setBitmap(null);
                releaseBuffer(previous);
                previous = bitmap;
                send(sendBuf);
            } else {
                releaseBuffer(bitmap);
            }
            long cost = SystemClock.uptimeMillis() - t0;
            drawMs = drawMs < 0 ? cost : drawMs * 0.8f + cost * 0.2f;
            statFrames++;
            long delay = (!changed && dirty > 0 && drawOnlyWhenChanged()) ? 45L : nextDelay();
            ui.postDelayed(this, delay);
        }
    };
    private long nextDelay() {
        long d = pollIntervalMs();
        float drawMult = drawOnlyWhenChanged() ? 2.0f : 4.0f;
        if (drawMs > 0) d = Math.max(d, (long) (drawMs * drawMult));
        if (encodeMs > 0) d = Math.max(d, (long) (encodeMs * 1.25f));
        long now = SystemClock.uptimeMillis();
        if (statAt == 0) statAt = now;
        else if (now - statAt >= 15000) {
            android.util.Log.i("K8SplitWidget", page() + " frames=" + statFrames + " skips=" + statSkips
                    + " draw=" + Math.round(drawMs) + "ms encode=" + Math.round(encodeMs) + "ms next=" + d + "ms");
            statAt = now;
            statFrames = statSkips = 0;
        }
        return d;
    }

    /** Encode off the UI thread, then hand the URI to the host on the UI thread. */
    private void send(final Bitmap frame) {
        if (writer == null) {
            synchronized (SplitWidget.class) {
                if (encoder == null) { encoder = new HandlerThread("k8-split-frames"); encoder.start(); }
            }
            writer = new Handler(encoder.getLooper());
        }
        final String page = page();
        final boolean jpeg = useJpeg();
        final String sentMeta = frameMeta();
        Bitmap dropped;
        synchronized (sendLock) {
            dropped = pendingFrame;
            pendingFrame = frame;
            pendingToken = token;
        }
        releaseBuffer(dropped);
        writer.removeCallbacksAndMessages(null);
        writer.post(new Runnable() {
            @Override public void run() {
                final Bitmap work;
                final String sent;
                synchronized (sendLock) {
                    work = pendingFrame;
                    sent = pendingToken;
                    pendingFrame = null;
                    pendingToken = null;
                }
                if (work == null) return;
                boolean ok = false;
                long e0 = SystemClock.uptimeMillis();
                java.io.File out = SplitFrames.file(getCacheDir(), page), tmp = new java.io.File(out.getPath() + ".tmp");
                try (java.io.FileOutputStream s = new java.io.FileOutputStream(tmp)) {
                    ok = work.compress(jpeg ? Bitmap.CompressFormat.JPEG : Bitmap.CompressFormat.PNG, jpeg ? 90 : 100, s);
                } catch (java.io.IOException e) {
                    ok = false;
                } finally { releaseBuffer(work); }
                if (ok) ok = tmp.renameTo(out);
                long ec = SystemClock.uptimeMillis() - e0;
                encodeMs = encodeMs < 0 ? ec : encodeMs * 0.8f + ec * 0.2f;
                if (!ok) return;
                ui.post(new Runnable() {
                    @Override public void run() {
                        lastFrameMeta.put(page, sentMeta);
                        deliverFrame(sent, jpeg);
                    }
                });
            }
        });
    }
    private void close() {
        if (client == null) return;
        ThemePrefs.of(this).unregisterOnSharedPreferenceChangeListener(prefsChanged);
        client = null;
        token = null;
        boolean wasReady = pageReady;
        boolean wasDemo = demo;
        int wasWidth = cardWidth;
        pageReady = false;
        panelReadyForDraw = false;
        if (route != null) {
            route.stopPassive(routeListener);
            route = null;
        }
        if (!demo) stopData();
        onClose();
        ui.removeCallbacksAndMessages(null);
        if (writer != null) writer.removeCallbacksAndMessages(null);
        Bitmap dropped;
        synchronized (sendLock) {
            dropped = pendingFrame;
            pendingFrame = null;
            pendingToken = null;
        }
        if (dropped != null && !dropped.isRecycled()) dropped.recycle();
        synchronized (pool) {
            closed = true;
            while (!pool.isEmpty()) {
                Bitmap b = pool.removeFirst();
                if (!b.isRecycled()) b.recycle();
            }
        }
        WebView old = panel;
        panel = null;
        if (previous != null && !previous.isRecycled()) previous.recycle();
        previous = null;
        if (old != null) {
            if (wasReady) parkWarmPanel(old, wasDemo, wasWidth, page());
            else old.destroy();
        }
    }
    @Override public IBinder onBind(Intent intent) {
        return SplitExtension.hasPanel() || EmuStock.on() ? incoming.getBinder() : null;
    }
    @Override public boolean onUnbind(Intent intent) { close(); return false; }
    @Override public void onDestroy() { close(); super.onDestroy(); }
}
