package io.github.k8home;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.SurfaceTexture;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;
import android.view.Surface;
import android.view.TextureView;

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

    interface Listener {
        void frameChanged(boolean ready);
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
     * test150: 테마는 주간인데 순정 내비가 야간 지도를 그릴 때(차 조명이 야간) 홈 지도만 밝게 보이게 한다.
     * 내비 설정·시스템 주야간은 건드리지 않고 이 칸을 그릴 때 색만 바꾼다: 밝기 반전 + 색상 180° 회전
     * (= CSS invert(1) hue-rotate(180deg)) → 어두운 바탕·밝은 도로가 밝은 바탕·어두운 도로로, 경로·물·숲 색은 대체로 그대로.
     */
    private static final float[] LIGHTEN = {
         0.574f, -1.430f, -0.144f, 0f, 255f,
        -0.426f, -0.430f, -0.144f, 0f, 255f,
        -0.426f, -1.430f,  0.856f, 0f, 255f,
         0f,      0f,      0f,     1f,   0f,
    };
    private boolean lighten;

    void setLighten(boolean on) {
        if (lighten == on) return;
        lighten = on;
        Paint paint = null;
        if (on) {
            paint = new Paint();
            paint.setColorFilter(new android.graphics.ColorMatrixColorFilter(LIGHTEN));
        }
        setLayerPaint(paint);
        invalidate();
        Log.i(TAG, "home map lighten " + on);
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
        } else {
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
        detachSurface();
        if (surface != null) surface.release();
        surface = null;
        return true;
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {
        if (active && attached) setFrameReady(true);
    }

    private void connectSurface() {
        if (!active || service == null || surface == null || !surface.isValid() || attached) return;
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
            return;
        }
        attached = transact(SURFACE_CREATED, new Arguments() {
            @Override public void write(Parcel parcel) {
                parcel.writeInt(1);
                surface.writeToParcel(parcel, 0);
            }
        });
        if (attached) sendSize(getWidth(), getHeight());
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
