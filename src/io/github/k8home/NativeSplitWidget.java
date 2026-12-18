package io.github.k8home;

import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.os.SystemClock;
import android.widget.RemoteViews;

/**
 * 1.0.50: WebView·JPEG·디스크 I/O·ContentProvider 없이 네이티브 Android Canvas로 직접 그려
 * 바뀐 가로 띠(RGB_565, 185KB)만 RemoteViews로 직송하는 초저지연 Blackr WidgetProtocol v1 위젯 베이스.
 *
 * - 616x602 슬롯을 4개 가로 띠(151+151+150+150)로 나누어 바뀐 띠만 최대 2개씩(<=372KB) 전송한다.
 * - 논리 좌표계는 split_panel.html 위젯 작업 영역과 동일한 783x765로 자동 스케일한다.
 * - 렌더·비교·전송은 전용 백그라운드 스레드에서 수행해 홈/하단바 UI 스레드를 0ms만 사용한다.
 */
public abstract class NativeSplitWidget extends Service {
    private static final int SUBSCRIBE = 1, UNSUBSCRIBE = 2, FRAME = 3;
    static final int WIDTH = 616, WIDTH_HMG = 540, WIDTH_NARROW = 522, HEIGHT = 602;
    static final float STAGE_W = 783f, STAGE_H = 765f;
    static final int BG_DAY = 0xff686765, BG_NIGHT = 0xff1b1a1b;

    private static final int TILES = 4;
    private static final int[] TILE_Y = { 0, 151, 302, 452 };
    private static final int[] TILE_H = { 151, 151, 150, 150 };
    private static final String[] TILE_NAMES = { "k8_tile_0", "k8_tile_1", "k8_tile_2", "k8_tile_3" };
    private static final int MAX_TILES_PER_MSG = 2;

    private static HandlerThread renderThread;
    // 1.0.91: 서비스 재생성(unbind→rebind) 시에도 9장(~1.9MB) 비트맵을 재할당·GC 하지 않도록 정적 1슬롯 풀로 재사용.
    private static final class BufferSet {
        int width;
        Bitmap fullBuf;
        Canvas fullCanvas;
        final Bitmap[] curTiles = new Bitmap[TILES];
        final Canvas[] curTileCanvas = new Canvas[TILES];
        final Bitmap[] prevTiles = new Bitmap[TILES];
        void recycle() {
            if (fullBuf != null && !fullBuf.isRecycled()) fullBuf.recycle();
            fullBuf = null;
            fullCanvas = null;
            for (int i = 0; i < TILES; i++) {
                if (curTiles[i] != null && !curTiles[i].isRecycled()) curTiles[i].recycle();
                curTiles[i] = null;
                curTileCanvas[i] = null;
                if (prevTiles[i] != null && !prevTiles[i].isRecycled()) prevTiles[i].recycle();
                prevTiles[i] = null;
            }
            width = 0;
        }
    }
    private static BufferSet pooledBuffers;
    private static final long BUFFER_KEEP_MS = 45_000L;
    private static final Runnable poolCleanup = new Runnable() {
        @Override public void run() {
            if (pooledBuffers != null) {
                pooledBuffers.recycle();
                pooledBuffers = null;
            }
        }
    };

    final Handler ui = new Handler(Looper.getMainLooper());
    private Handler renderer;
    private volatile Messenger client;
    private volatile String token;
    private volatile boolean currentDark;
    private volatile String language;
    private volatile boolean narrowCard;
    private volatile int cardWidth = WIDTH;
    final String language() { return language; }
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener prefsChanged =
        new android.content.SharedPreferences.OnSharedPreferenceChangeListener() {
            @Override public void onSharedPreferenceChanged(android.content.SharedPreferences prefs, String key) {
                syncLanguage();
                syncCardGeometry();
            }
        };

    private void syncCardGeometry() {
        if (client == null) return;
        int nextW = resolveCardWidth();
        boolean nextNarrow = nextW < WIDTH;
        if (nextW == cardWidth && nextNarrow == narrowCard) return;
        narrowCard = nextNarrow;
        cardWidth = nextW;
        layoutId = getResources().getIdentifier(layoutNameForWidth(cardWidth), "layout", getPackageName());
        invalidateFrame(true);
    }

    private void syncLanguage() {
        String next = ThemePrefs.language(this);
        if (!next.equals(language)) {
            language = next;
            invalidateFrame();
        }
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        syncLanguage();
    }
    private boolean hostDark, demo;
    private StockRoute route;
    private volatile int layoutId;
    private final int[] tileIds = new int[TILES];

    // 렌더 스레드 전용 상태
    private final Object dirtyLock = new Object();
    private boolean renderPending;
    private boolean forceFull;
    private boolean firstSent;
    private Bitmap fullBuf;
    private Canvas fullCanvas;
    private final Bitmap[] curTiles = new Bitmap[TILES];
    private final Canvas[] curTileCanvas = new Canvas[TILES];
    private final Bitmap[] prevTiles = new Bitmap[TILES];
    private final int[] changedIdx = new int[TILES];
    private final Rect srcRect = new Rect();
    private final Rect dstRect = new Rect();

    private float drawMs = -1, sendMs = -1;
    private long statAt, statFrames, statTiles;

    abstract String page();
    abstract void startData();
    abstract void stopData();
    /** 783x765 논리 좌표계에 화면을 그린다(백그라운드 렌더 스레드에서 호출됨). */
    abstract void render(Canvas canvas, boolean dark);

    String layoutName() { return "k8_split_tiled"; }
    // 1.0.87/1.0.94: 좁은 카드(우리 공조바 94px → 522, HMG 공조바 76px → 540) 1:1 틀 선택.
    String narrowLayoutName() { return "k8_split_tiled_narrow"; }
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
    void onOpen() {}
    void onClose() {}
    void configure(RemoteViews views) {}
    final boolean isDemo() { return demo; }
    final boolean isDark() { return currentDark; }

    private final StockRoute.Listener routeListener = new StockRoute.Listener() {
        @Override public void routeChanged(boolean important) {
            ui.post(new Runnable() {
                @Override public void run() { syncDayNight(); }
            });
        }
    };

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

    private void open(boolean darkFromHost, int width) {
        cardWidth = width;
        narrowCard = width < WIDTH;
        layoutId = getResources().getIdentifier(layoutNameForWidth(cardWidth), "layout", getPackageName());
        for (int i = 0; i < TILES; i++) {
            tileIds[i] = getResources().getIdentifier(TILE_NAMES[i], "id", getPackageName());
        }
        ThemePrefs.of(this).registerOnSharedPreferenceChangeListener(prefsChanged);
        language = ThemePrefs.language(this);
        hostDark = darkFromHost;
        int sn = demo ? -1 : StockRoute.peekNight(this);
        currentDark = sn >= 0 ? (sn == 1) : hostDark;
        synchronized (NativeSplitWidget.class) {
            if (renderThread == null) {
                renderThread = new HandlerThread("k8-native-split");
                renderThread.start();
            }
        }
        renderer = new Handler(renderThread.getLooper());
        renderer.removeCallbacks(poolCleanup);
        synchronized (dirtyLock) {
            renderPending = false;
            forceFull = true;
            firstSent = false;
        }
        if (!demo) {
            route = StockRoute.of(this);
            route.startPassive(routeListener);
        }
        onOpen();
        if (!demo) startData();
        invalidateFrame(true);
    }

    private void syncDayNight() {
        if (demo || route == null || client == null) return;
        int n = route.snapshot().night;
        if (n < 0) return;
        boolean next = (n == 1);
        if (next == currentDark) return;
        currentDark = next;
        invalidateFrame(true);
    }

    /** 데이터 변경 시 호출. 진행 중인 렌더가 있으면 완료 즉시 최신 상태로 1회 더 그려 마지막 값이 절대 누락되지 않는다. */
    final void invalidateFrame() {
        invalidateFrame(false);
    }

    final void invalidateFrame(boolean full) {
        Handler r = renderer;
        if (client == null || r == null) return;
        boolean schedule;
        synchronized (dirtyLock) {
            if (full) forceFull = true;
            schedule = !renderPending;
            renderPending = true;
        }
        if (schedule) r.post(renderTask);
    }

    private final Runnable renderTask = new Runnable() {
        @Override public void run() {
            while (true) {
                final Messenger target = client;
                final String sentToken = token;
                if (target == null || sentToken == null) return;
                if (!SplitExtension.hasPanel() && !EmuStock.on()) {
                    ui.post(new Runnable() { @Override public void run() { close(); } });
                    return;
                }
                final boolean full;
                synchronized (dirtyLock) {
                    if (!renderPending) return;
                    renderPending = false;
                    full = forceFull;
                    forceFull = false;
                }

                long t0 = SystemClock.uptimeMillis();
                int w = cardWidth;
                int curLayout = layoutId;
                ensureBuffers(w);
                boolean dark = currentDark;
                fullBuf.eraseColor(dark ? BG_NIGHT : BG_DAY);
                int save = fullCanvas.save();
                if (w == WIDTH) {
                    fullCanvas.scale(w / STAGE_W, HEIGHT / STAGE_H);
                } else {
                    float sx = w / STAGE_W;
                    float topPad = (HEIGHT - STAGE_H * sx) * 0.5f;
                    fullCanvas.translate(0f, topPad);
                    fullCanvas.scale(sx, sx);
                }
                render(fullCanvas, dark);
                fullCanvas.restoreToCount(save);

                int changedCount = 0;
                for (int i = 0; i < TILES; i++) {
                    srcRect.set(0, TILE_Y[i], w, TILE_Y[i] + TILE_H[i]);
                    dstRect.set(0, 0, w, TILE_H[i]);
                    curTileCanvas[i].drawBitmap(fullBuf, srcRect, dstRect, null);
                    if (full || !firstSent || prevTiles[i] == null || prevTiles[i].getWidth() != w
                            || !curTiles[i].sameAs(prevTiles[i])) {
                        changedIdx[changedCount++] = i;
                    }
                }
                long tDraw = SystemClock.uptimeMillis() - t0;

                if (changedCount > 0) {
                    long s0 = SystemClock.uptimeMillis();
                    boolean ok = true;
                    for (int pos = 0; pos < changedCount; pos += MAX_TILES_PER_MSG) {
                        if (client == null || !sentToken.equals(token)) { ok = false; break; }
                        RemoteViews views = new RemoteViews(getPackageName(), curLayout);
                        int end = Math.min(changedCount, pos + MAX_TILES_PER_MSG);
                        for (int k = pos; k < end; k++) {
                            int ti = changedIdx[k];
                            views.setImageViewBitmap(tileIds[ti], curTiles[ti]);
                        }
                        if (!firstSent || pos == 0) configure(views);
                        Message msg = Message.obtain(null, FRAME);
                        Bundle data = new Bundle();
                        data.putString("instance", sentToken);
                        data.putInt("version", 1);
                        data.putParcelable("remote_views", views);
                        msg.setData(data);
                        try {
                            target.send(msg);
                        } catch (RemoteException e) {
                            ok = false;
                            ui.post(new Runnable() { @Override public void run() { close(); } });
                            break;
                        }
                    }
                    if (ok) {
                        firstSent = true;
                        for (int k = 0; k < changedCount; k++) {
                            int ti = changedIdx[k];
                            Bitmap tmp = prevTiles[ti];
                            prevTiles[ti] = curTiles[ti];
                            if (tmp == null || tmp.isRecycled() || tmp.getWidth() != w) {
                                if (tmp != null && !tmp.isRecycled()) tmp.recycle();
                                tmp = Bitmap.createBitmap(w, TILE_H[ti], Bitmap.Config.RGB_565);
                            }
                            curTiles[ti] = tmp;
                            if (curTileCanvas[ti] == null) curTileCanvas[ti] = new Canvas(curTiles[ti]);
                            else curTileCanvas[ti].setBitmap(curTiles[ti]);
                        }
                    }
                    long tSend = SystemClock.uptimeMillis() - s0;
                    drawMs = drawMs < 0 ? tDraw : drawMs * 0.8f + tDraw * 0.2f;
                    sendMs = sendMs < 0 ? tSend : sendMs * 0.8f + tSend * 0.2f;
                    statFrames++;
                    statTiles += changedCount;
                    long now = SystemClock.uptimeMillis();
                    if (statAt == 0) statAt = now;
                    else if (now - statAt >= 15000) {
                        android.util.Log.i("K8NativeWidget", page() + " frames=" + statFrames
                                + " tiles=" + statTiles
                                + " draw=" + Math.round(drawMs) + "ms send=" + Math.round(sendMs) + "ms");
                        statAt = now;
                        statFrames = statTiles = 0;
                    }
                }
            }
        }
    };

    private void ensureBuffers(int w) {
        if (fullBuf == null && pooledBuffers != null) {
            BufferSet bs = pooledBuffers;
            pooledBuffers = null;
            if (bs.width == w && bs.fullBuf != null && !bs.fullBuf.isRecycled()) {
                fullBuf = bs.fullBuf;
                fullCanvas = bs.fullCanvas;
                for (int i = 0; i < TILES; i++) {
                    curTiles[i] = bs.curTiles[i];
                    curTileCanvas[i] = bs.curTileCanvas[i];
                    prevTiles[i] = bs.prevTiles[i];
                }
            } else {
                bs.recycle();
            }
        }
        if (fullBuf != null && !fullBuf.isRecycled() && fullBuf.getWidth() != w) {
            recycleBuffers();
        }
        if (fullBuf == null || fullBuf.isRecycled()) {
            fullBuf = Bitmap.createBitmap(w, HEIGHT, Bitmap.Config.RGB_565);
            fullCanvas = new Canvas(fullBuf);
        }
        for (int i = 0; i < TILES; i++) {
            if (curTiles[i] == null || curTiles[i].isRecycled() || curTiles[i].getWidth() != w) {
                if (curTiles[i] != null && !curTiles[i].isRecycled()) curTiles[i].recycle();
                curTiles[i] = Bitmap.createBitmap(w, TILE_H[i], Bitmap.Config.RGB_565);
                curTileCanvas[i] = new Canvas(curTiles[i]);
            }
        }
    }

    private void parkOrRecycleBuffers(Handler r) {
        if (fullBuf != null && !fullBuf.isRecycled()) {
            if (pooledBuffers != null) pooledBuffers.recycle();
            BufferSet bs = new BufferSet();
            bs.width = fullBuf.getWidth();
            bs.fullBuf = fullBuf;
            bs.fullCanvas = fullCanvas;
            for (int i = 0; i < TILES; i++) {
                bs.curTiles[i] = curTiles[i];
                bs.curTileCanvas[i] = curTileCanvas[i];
                bs.prevTiles[i] = prevTiles[i];
                curTiles[i] = null;
                curTileCanvas[i] = null;
                prevTiles[i] = null;
            }
            fullBuf = null;
            fullCanvas = null;
            firstSent = false;
            pooledBuffers = bs;
            r.removeCallbacks(poolCleanup);
            r.postDelayed(poolCleanup, BUFFER_KEEP_MS);
            return;
        }
        recycleBuffers();
    }

    private void recycleBuffers() {
        if (fullBuf != null && !fullBuf.isRecycled()) fullBuf.recycle();
        fullBuf = null;
        fullCanvas = null;
        for (int i = 0; i < TILES; i++) {
            if (curTiles[i] != null && !curTiles[i].isRecycled()) curTiles[i].recycle();
            curTiles[i] = null;
            curTileCanvas[i] = null;
            if (prevTiles[i] != null && !prevTiles[i].isRecycled()) prevTiles[i].recycle();
            prevTiles[i] = null;
        }
        firstSent = false;
    }

    private void close() {
        if (client == null) return;
        ThemePrefs.of(this).unregisterOnSharedPreferenceChangeListener(prefsChanged);
        client = null;
        token = null;
        synchronized (dirtyLock) {
            renderPending = false;
            forceFull = false;
        }
        if (route != null) {
            route.stopPassive(routeListener);
            route = null;
        }
        if (!demo) stopData();
        onClose();
        ui.removeCallbacksAndMessages(null);
        final Handler r = renderer;
        renderer = null;
        if (r != null) {
            r.removeCallbacks(renderTask);
            r.post(new Runnable() {
                @Override public void run() { parkOrRecycleBuffers(r); }
            });
        }
    }

    @Override public IBinder onBind(Intent intent) {
        return SplitExtension.hasPanel() || EmuStock.on() ? incoming.getBinder() : null;
    }
    @Override public boolean onUnbind(Intent intent) { close(); return false; }
    @Override public void onDestroy() { close(); super.onDestroy(); }
}
