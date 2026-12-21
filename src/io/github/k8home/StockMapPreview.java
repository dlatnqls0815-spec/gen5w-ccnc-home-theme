package io.github.k8home;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.SurfaceTexture;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;
import android.view.TextureView;

import java.util.Arrays;

/**
 * Hosts a rendering surface that the stock navigation draws into. Home mode is the Gen5W home map
 * widget (calls 1/2/3). Split mode is the right split-screen view that the stock RightScreenHome
 * uses (calls 22 create with width/height, 16 destroy); the navigation draws its own map, route and
 * turn arrow there. Call numbers come from com.mnsoft.navi.IInterfaceService in both apps' odex.
 */
final class StockMapPreview extends TextureView implements TextureView.SurfaceTextureListener, ServiceConnection {
    private static final String TAG = "K8HomeMap";
    private static final String DESCRIPTOR = "com.mnsoft.navi.IInterfaceService";
    private static final ComponentName RENDERER =
        new ComponentName(StockNavigation.PACKAGE, StockNavigation.PACKAGE + ".InterfaceService");
    private static final int SURFACE_CREATED = IBinder.FIRST_CALL_TRANSACTION;
    private static final int SURFACE_CHANGED = IBinder.FIRST_CALL_TRANSACTION + 1;
    private static final int SURFACE_DESTROYED = IBinder.FIRST_CALL_TRANSACTION + 2;
    private static final int HOME_WIDGET_FORMAT = 0x3201;
    private static final int SPLIT_CREATED = 0x16;
    private static final int SPLIT_DESTROYED = 0x10;
    /** The navigation draws the home widget at most this many pixels wide, left-aligned (measured on the
     *  K8 5W: 836 px drawn in a 911 px slot, 2026-11-22). Wider slots are filled by an even zoom. */
    private static final int HOME_DRAW_MAX_WIDTH = 836;

    private final Listener listener;
    private final boolean split;
    private IBinder service;
    private Surface surface;
    private boolean active, bound, attached, frameReady;
    private long attachTimestamp;

    interface Listener {
        void frameChanged(boolean ready);
        void mapLightChanged(boolean lighten, boolean mapBright);
    }

    StockMapPreview(Context context, Listener listener) {
        this(context, listener, false);
    }

    StockMapPreview(Context context, Listener listener, boolean split) {
        super(context);
        this.listener = listener;
        this.split = split;
        setOpaque(false);
        setSurfaceTextureListener(this);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /**
     * test150 / test154: 테마가 주간(화이트)일 때 순정 내비 홈 지도가 실제로 어두운(다크/야간) 지도를 그리고 있으면
     * 자동으로 밝게 보정한다(색 반전 + 색상 180° 회전 = CSS invert(1) hue-rotate(180deg)).
     * 순정 내비가 이미 밝은(주간) 지도를 그리고 있으면 이중 반전 없이 그대로 둔다.
     * 차량 조도(ILLUMINATE)만 믿지 않고 TextureView 원본 프레임의 소형 샘플(24x16) 중앙 휘도로 자동 판별한다.
     */
    private static final float[] LIGHTEN = {
         0.574f, -1.430f, -0.144f, 0f, 255f,
        -0.426f, -0.430f, -0.144f, 0f, 255f,
        -0.426f, -1.430f,  0.856f, 0f, 255f,
         0f,      0f,      0f,     1f,   0f,
    };
    private static final int PROBE_W = 24;
    private static final int PROBE_H = 16;
    private static final long PROBE_INTERVAL_MS = 1000L;
    private static final long PROBE_SAFETY_MS = 20000L;
    private static final int LUMA_DARK_BELOW = 110;
    private static final int LUMA_BRIGHT_ABOVE = 145;

    private boolean wantLight;
    private boolean hintNaviNight;
    /** -1 미측정, 1 순정 지도가 어두움(다크/야간), 0 순정 지도가 이미 밝음(주간/화이트). */
    private int detectedDark = -1;
    private boolean lighten;
    private boolean mapBright;
    private boolean lightNotified;
    private boolean probePending;
    private long lastProbeAt;
    private Bitmap probeBitmap;
    private final int[] probePixels = new int[PROBE_W * PROBE_H];
    private final int[] probeLuma = new int[16 * 12];
    private final Runnable probeTask = new Runnable() {
        @Override public void run() {
            probePending = false;
            probeBrightness(true);
        }
    };

    boolean isLighten() { return lighten; }
    boolean isMapBright() { return mapBright; }

    void setWantLight(boolean want, boolean naviNightHint) {
        if (split) return;
        boolean changed = (wantLight != want || hintNaviNight != naviNightHint);
        wantLight = want;
        hintNaviNight = naviNightHint;
        if (!wantLight) {
            probePending = false;
            removeCallbacks(probeTask);
            blackProbes = 0;
            detectedDark = -1;   // 야간 동안 지도 밝기가 바뀔 수 있어 다음 주간 전환 시 신선하게 재판별
            updateEffectiveLight(false, false);
            return;
        }
        if (detectedDark >= 0) {
            updateEffectiveLight(detectedDark == 1, true);
        } else {
            updateEffectiveLight(hintNaviNight, hintNaviNight);
        }
        if (active && frameReady && isAvailable()) {
            if (changed || detectedDark < 0) scheduleProbe(detectedDark < 0 ? 150L : 250L);
        }
    }

    /** 기존 호출 호환용: want=true 이면 자동 감지 활성, false 이면 해제. */
    void setLighten(boolean on) {
        setWantLight(on, on);
    }

    void scheduleProbe(long delayMs) {
        if (split || !wantLight) return;
        removeCallbacks(probeTask);
        probePending = true;
        postDelayed(probeTask, Math.max(0L, delayMs));
    }

    /** 40fps 프레임 콜백에서 이미 예약된 probeTask 를 취소·기아시키지 않고 비어 있을 때만 예약한다. */
    private void scheduleProbeIfIdle(long delayMs) {
        if (split || !wantLight || probePending) return;
        probePending = true;
        postDelayed(probeTask, Math.max(0L, delayMs));
    }

    private void applyLayerPaint() {
        Paint paint = null;
        if (lighten) {
            paint = new Paint();
            paint.setColorFilter(new ColorMatrixColorFilter(LIGHTEN));
        }
        setLayerPaint(paint);
        invalidate();
    }

    private void updateEffectiveLight(boolean nextLighten, boolean nextBright) {
        boolean filterChanged = (lighten != nextLighten);
        boolean stateChanged = filterChanged || (mapBright != nextBright) || !lightNotified;
        lighten = nextLighten;
        mapBright = nextBright;
        if (filterChanged) {
            applyLayerPaint();
            Log.i(TAG, "home map lighten " + lighten + " (bright=" + mapBright + ", detectedDark=" + detectedDark + ")");
        }
        if (stateChanged) {
            lightNotified = true;
            listener.mapLightChanged(lighten, mapBright);
        }
    }

    private boolean isSlotVisiblyShown() {
        if (getVisibility() != VISIBLE || getAlpha() <= 0f) return false;
        android.view.ViewParent p = getParent();
        if (p instanceof android.view.View) {
            android.view.View pv = (android.view.View) p;
            if (pv.getVisibility() != VISIBLE || pv.getAlpha() <= 0f) return false;
        }
        return true;
    }

    private int blackProbes;

    private void probeBrightness(boolean forced) {
        if (split || !wantLight || !active || !frameReady || !isAvailable() || !isSlotVisiblyShown()) return;
        long now = SystemClock.elapsedRealtime();
        if (!forced && detectedDark >= 0 && now - lastProbeAt < PROBE_SAFETY_MS) return;
        if (getWidth() <= 0 || getHeight() <= 0) return;
        try {
            if (probeBitmap == null || probeBitmap.isRecycled()) {
                probeBitmap = Bitmap.createBitmap(PROBE_W, PROBE_H, Bitmap.Config.RGB_565);
            }
            getBitmap(probeBitmap);
            lastProbeAt = now;
            inspectSampleBitmap(probeBitmap);
        } catch (RuntimeException ignored) {
            // 서피스 전환 중 getBitmap 실패는 다음 프레임에서 재시도
        }
    }

    /**
     * 순정 내비 원본 프레임 비트맵(24x16 또는 임의 크기)의 중앙 영역 휘도 중앙값으로 다크/화이트 지도를 판별한다.
     * 순정 내비 첫 프레임이 아직 전부 검은색(maxLuma <= 3)이면 오판 방지를 위해 건너뛰고 잠시 뒤 재측정한다.
     */
    private void inspectSampleBitmap(Bitmap bmp) {
        if (split || bmp == null || bmp.isRecycled()) return;
        int bw = bmp.getWidth(), bh = bmp.getHeight();
        if (bw <= 0 || bh <= 0) return;
        int count = 0;
        int maxLuma = 0;
        if (bw == PROBE_W && bh == PROBE_H) {
            bmp.getPixels(probePixels, 0, PROBE_W, 0, 0, PROBE_W, PROBE_H);
            for (int y = 2; y < 14; y++) {
                int row = y * PROBE_W;
                for (int x = 4; x < 20; x++) {
                    int c = probePixels[row + x];
                    int luma = ((Color.red(c) * 77) + (Color.green(c) * 150) + (Color.blue(c) * 29)) >> 8;
                    if (luma > maxLuma) maxLuma = luma;
                    probeLuma[count++] = luma;
                }
            }
        } else {
            for (int yi = 0; yi < 12; yi++) {
                int y = Math.min(bh - 1, Math.max(0, (bh * (yi + 2)) / 16));
                for (int xi = 0; xi < 16; xi++) {
                    int x = Math.min(bw - 1, Math.max(0, (bw * (xi + 4)) / 24));
                    int c = bmp.getPixel(x, y);
                    int luma = ((Color.red(c) * 77) + (Color.green(c) * 150) + (Color.blue(c) * 29)) >> 8;
                    if (luma > maxLuma) maxLuma = luma;
                    probeLuma[count++] = luma;
                }
            }
        }
        if (count == 0) return;
        if (maxLuma <= 3) {
            // 1.0.11: 검은 프레임이 계속되면 0.35초마다 끝없이 UI 스레드에서 GPU 읽기를 했다 → 6번 뒤부터는 2초 간격
            if (wantLight) scheduleProbe(++blackProbes <= 6 ? 350L : 2000L);
            return;
        }
        blackProbes = 0;
        Arrays.sort(probeLuma, 0, count);
        int med = probeLuma[count / 2];
        int nextDark = detectedDark;
        if (med < LUMA_DARK_BELOW) nextDark = 1;
        else if (med > LUMA_BRIGHT_ABOVE) nextDark = 0;
        if (nextDark != detectedDark) {
            detectedDark = nextDark;
            Log.i(TAG, "home map probe luma=" + med + " max=" + maxLuma + " dark=" + (detectedDark == 1));
        }
        if (wantLight && detectedDark >= 0) {
            updateEffectiveLight(detectedDark == 1, true);
        } else if (wantLight) {
            scheduleProbeIfIdle(1500L);   // 중간 휘도 [110..145] 구간에서 매 프레임 재측정 방지
        }
    }

    void setActive(boolean value) {
        if (active == value) return;
        active = value;
        if (active) {
            try {
                bound = getContext().bindService(new Intent().setComponent(RENDERER), this, Context.BIND_AUTO_CREATE);
            } catch (SecurityException failure) {
                Log.w(TAG, "Navigation preview service not authorized", failure);
            }
            if (!bound) {
                // 1.0.142: 실패해도 연결이 홈(Activity)에 등록돼 남아 홈 종료 때 ServiceConnectionLeaked 가 났다.
                try { getContext().unbindService(this); } catch (RuntimeException ignored) { }
            }
        } else {
            probePending = false;
            removeCallbacks(probeTask);
            detachSurface();
            if (bound) getContext().unbindService(this);
            bound = false;
            service = null;
        }
    }

    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
        if (!active) return;
        try {
            if (!DESCRIPTOR.equals(binder.getInterfaceDescriptor())) return;
        } catch (RemoteException failure) {
            return;
        }
        service = binder;
        connectSurface();
    }

    @Override public void onServiceDisconnected(ComponentName name) {
        service = null;
        attached = false;
        setFrameReady(false);
    }

    private void fitHomeDrawing(int width, int height) {
        if (split || width <= HOME_DRAW_MAX_WIDTH || height <= 0) {
            setTransform(null);
            return;
        }
        float zoom = width / (float) HOME_DRAW_MAX_WIDTH;
        Matrix matrix = new Matrix();
        matrix.setScale(zoom, zoom, 0, height / 2f);
        setTransform(matrix);
    }

    /** 현재 라이브 순정 지도 텍스처를 fitHomeDrawing 과 동일한 구도로 1장 캡처한다. */
    Bitmap captureSnapshot(int maxWidth) {
        if (!active || !frameReady || !isAvailable()) return null;
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return null;
        int tw = Math.min(w, Math.max(160, maxWidth));
        int th = Math.max(80, Math.round(h * (tw / (float) w)));
        try {
            Bitmap raw = Bitmap.createBitmap(tw, th, Bitmap.Config.RGB_565);
            getBitmap(raw);
            if (!split && wantLight) {
                lastProbeAt = SystemClock.elapsedRealtime();
                inspectSampleBitmap(raw);
            }
            if (split || w <= HOME_DRAW_MAX_WIDTH) return raw;
            float zoom = w / (float) HOME_DRAW_MAX_WIDTH;
            Bitmap out = Bitmap.createBitmap(tw, th, Bitmap.Config.RGB_565);
            Canvas canvas = new Canvas(out);
            Matrix matrix = new Matrix();
            matrix.setScale(zoom, zoom, 0, th / 2f);
            Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
            canvas.drawBitmap(raw, matrix, paint);
            raw.recycle();
            return out;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
        fitHomeDrawing(width, height);
        if (lighten) applyLayerPaint();
        surface = new Surface(texture);
        connectSurface();
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) {
        fitHomeDrawing(width, height);
        if (!attached) return;
        if (split) {
            detachSurface();
            connectSurface();
        } else {
            sendSize(width, height);
        }
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        probePending = false;
        removeCallbacks(probeTask);
        blackProbes = 0;
        detachSurface();
        if (surface != null) surface.release();
        surface = null;
        return true;
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {
        if (active && attached) {
            if (split) {
                // KitKat TextureView.onVisibilityChanged 가 빈/이전 SurfaceTexture 에 강제 update() 를 돌려
                // 검은 프레임(ts==0 또는 attach 직전 ts)으로 frameReady=true 오인식하는 것을 차단한다.
                long ts = texture != null ? texture.getTimestamp() : 0L;
                if (ts == 0L || ts == attachTimestamp) return;
            }
            boolean wasReady = frameReady;
            setFrameReady(true);
            if (!split && wantLight && isSlotVisiblyShown()) {
                long now = SystemClock.elapsedRealtime();
                if (!wasReady) {
                    scheduleProbeIfIdle(180L);
                } else if (detectedDark < 0) {
                    if (now - lastProbeAt >= PROBE_INTERVAL_MS) scheduleProbeIfIdle(200L);
                } else if (now - lastProbeAt >= PROBE_SAFETY_MS) {
                    // 판별 확정 뒤에는 20초 안전망만 지연 예약(프레임 콜백 내 동기 GPU readback 금지)
                    scheduleProbeIfIdle(250L);
                }
            }
        }
    }

    private void connectSurface() {
        if (!active || service == null || surface == null || !surface.isValid() || attached) return;
        SurfaceTexture st = getSurfaceTexture();
        attachTimestamp = st != null ? st.getTimestamp() : 0L;
        if (split) {
            final int width = getWidth(), height = getHeight();
            if (width <= 0 || height <= 0) return;
            attached = transact(SPLIT_CREATED, new Arguments() {
                @Override public void write(Parcel parcel) {
                    parcel.writeInt(1);
                    surface.writeToParcel(parcel, 0);
                    parcel.writeInt(width);
                    parcel.writeInt(height);
                }
            });
            if (!attached) attachTimestamp = 0L;
            return;
        }
        attached = transact(SURFACE_CREATED, new Arguments() {
            @Override public void write(Parcel parcel) {
                parcel.writeInt(1);
                surface.writeToParcel(parcel, 0);
            }
        });
        if (attached) sendSize(getWidth(), getHeight());
        else attachTimestamp = 0L;
    }

    private void sendSize(final int width, final int height) {
        if (width <= 0 || height <= 0) return;
        boolean sized = transact(SURFACE_CHANGED, new Arguments() {
            @Override public void write(Parcel parcel) {
                parcel.writeString("");
                parcel.writeInt(HOME_WIDGET_FORMAT);
                parcel.writeInt(width);
                parcel.writeInt(height);
            }
        });
        if (!sized) detachSurface();
    }

    private void detachSurface() {
        attachTimestamp = 0L;
        if (attached) {
            attached = false;
            transact(split ? SPLIT_DESTROYED : SURFACE_DESTROYED, new Arguments() {
                @Override public void write(Parcel parcel) {
                    parcel.writeString(split ? "" : getContext().getPackageName());
                }
            });
        }
        setFrameReady(false);
    }

    private void setFrameReady(boolean ready) {
        if (frameReady == ready) return;
        frameReady = ready;
        listener.frameChanged(ready);
    }

    private interface Arguments {
        void write(Parcel parcel);
    }

    private boolean transact(int operation, Arguments arguments) {
        if (service == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            arguments.write(data);
            if (!service.transact(operation, data, reply, 0)) return false;
            reply.readException();
            return true;
        } catch (RemoteException | RuntimeException failure) {
            Log.w(TAG, "Navigation preview unavailable", failure);
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
