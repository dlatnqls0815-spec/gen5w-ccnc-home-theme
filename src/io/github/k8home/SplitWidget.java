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
    // 1.0.84: side climate rail(76px) ON 시 564x626 슬롯 - 12px 여백 = 540x602 동적 대응.
    private static final int WIDTH = 616, WIDTH_NARROW = 522, HEIGHT = 602;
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
    private final java.util.ArrayDeque<Bitmap> pool = new java.util.ArrayDeque<Bitmap>(3);
    private final Object sendLock = new Object();
    private Bitmap pendingFrame;
    private String pendingToken;
    private boolean closed = true;
    private boolean demo;
    private boolean narrowCard;
    private int cardWidth = WIDTH;
    private boolean hostDark, currentDark, pageReady;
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
    // 1.0.87: 좁은 카드는 "내용 522 | 빈칸 94(공조바 자리)" 로 나눈 틀. 예전엔 같은 틀이라 좁은 그림이 616 으로 늘어 공조바 밑에 깔렸다.
    String narrowLayoutName() { return "k8_split_widget_narrow"; }
    long pollIntervalMs() { return "weather".equals(page()) ? 1000 : 350; }
    boolean forceSend() { return false; }
    /** 1.0.43: true 면 js()·밤낮 변경이 없을 때 그림을 다시 그리지 않는다(CSS 애니메이션이 없는 화면만). */
    boolean drawOnlyWhenChanged() { return false; }
    /** 1.0.48/1.0.49: true 면 불투명 배경 위젯을 RGB_565 + JPEG(q=85)으로 압축해 그림·인코딩 지연을 대폭 줄인다. */
    boolean useJpeg() { return false; }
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
            boolean hostNarrow = EmuStock.on() && b.containsKey("k8_narrow")
                ? b.getBoolean("k8_narrow")
                : ThemePrefs.sideClimateAligned(SplitWidget.this);
            open(!"light".equals(b.getString("theme")), hostNarrow);
        }
    });

    private void open(final boolean darkFromHost, final boolean narrow) {
        narrowCard = narrow;
        cardWidth = narrow ? WIDTH_NARROW : WIDTH;
        layout = getResources().getIdentifier(narrow ? narrowLayoutName() : layoutName(), "layout", getPackageName());
        image = getResources().getIdentifier("k8_split_image", "id", getPackageName());
        ThemePrefs.of(this).registerOnSharedPreferenceChangeListener(prefsChanged);
        hostDark = darkFromHost;
        pageReady = false;
        synchronized (pool) { closed = false; }
        dirty = 3;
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
        panel.measure(View.MeasureSpec.makeMeasureSpec(cardWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
        panel.layout(0, 0, cardWidth, HEIGHT);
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
    private void syncCardGeometry() {
        if (panel == null || client == null) return;
        boolean nextNarrow = ThemePrefs.sideClimateAligned(this);
        int nextW = nextNarrow ? WIDTH_NARROW : WIDTH;
        if (nextW == cardWidth && nextNarrow == narrowCard) return;
        narrowCard = nextNarrow;
        cardWidth = nextW;
        layout = getResources().getIdentifier(narrowCard ? narrowLayoutName() : layoutName(), "layout", getPackageName());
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
            panel.evaluateJavascript("window.dispatchEvent(new Event('resize'))", null);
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
                if (client != null && pageReady && drawOnlyWhenChanged()) {
                    dirty = Math.max(dirty, 3);
                    requestDraw(0);
                }
            }
        });
    }
    private final Runnable draw = new Runnable() {
        @Override public void run() {
            if (client == null || panel == null) return;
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
            Canvas canvas = new Canvas(bitmap);
            panel.draw(canvas);
            boolean changed = !bitmap.sameAs(previous);
            if (changed || force) {
                Bitmap sendBuf = obtainBuffer(cfg);
                new Canvas(sendBuf).drawBitmap(bitmap, 0, 0, null);
                releaseBuffer(previous);
                previous = bitmap;
                send(sendBuf);
            } else {
                releaseBuffer(bitmap);
            }
            long cost = SystemClock.uptimeMillis() - t0;
            drawMs = drawMs < 0 ? cost : drawMs * 0.8f + cost * 0.2f;
            statFrames++;
            long delay = (!changed && dirty > 0 && drawOnlyWhenChanged()) ? 25L : nextDelay();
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
                    ok = work.compress(jpeg ? Bitmap.CompressFormat.JPEG : Bitmap.CompressFormat.PNG, jpeg ? 85 : 100, s);
                } catch (java.io.IOException e) {
                    ok = false;
                } finally { releaseBuffer(work); }
                if (ok) ok = tmp.renameTo(out);
                long ec = SystemClock.uptimeMillis() - e0;
                encodeMs = encodeMs < 0 ? ec : encodeMs * 0.8f + ec * 0.2f;
                if (!ok) return;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (client == null || sent == null || !sent.equals(token)) return;
                        RemoteViews views = new RemoteViews(getPackageName(), layout);
                        views.setImageViewUri(image, SplitFrames.uri(page, ++frameSeq, jpeg));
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
        ThemePrefs.of(this).unregisterOnSharedPreferenceChangeListener(prefsChanged);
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
        if (old != null) old.destroy();
    }
    @Override public IBinder onBind(Intent intent) {
        return SplitExtension.hasPanel() || EmuStock.on() ? incoming.getBinder() : null;
    }
    @Override public boolean onUnbind(Intent intent) { close(); return false; }
    @Override public void onDestroy() { close(); super.onDestroy(); }
}
