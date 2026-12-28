package io.github.k8home;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.PixelFormat;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.RemoteViews;

/**
 * Non-HMG split-panel host for external WidgetProtocol v1 providers (specifically ccNC Media Bridge:
 * io.github.k8mediabridge/.split.MediaSplitWidgetService).
 *
 * Only attaches when NavBarService's own non-HMG split panel is active AND on the "mediabridge" page.
 * Zero windows / zero bindings / zero CPU overhead when ccNC Media Bridge is absent or another page is active.
 */
final class ExternalSplitHost {
    interface Callbacks {
        void onStepPage(int delta);
        void onCloseSplit();
    }

    private static final String TAG = "K8ExternalSplit";
    private static final String PKG = "io.github.k8mediabridge";
    private static final String CLS = "io.github.k8mediabridge.split.MediaSplitWidgetService";
    private static final String INSTANCE_ID = "k8home-split-1";
    private static final int MSG_SUBSCRIBE = 1;
    private static final int MSG_UNSUBSCRIBE = 2;
    private static final int MSG_FRAME = 3;

    private final Context ctx;
    private final WindowManager windows;
    private final Callbacks callbacks;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private SwipeHostFrame root;
    private WindowManager.LayoutParams params;
    private boolean attached;
    private boolean hidden;
    private boolean darkTheme = true;

    private Messenger service;
    private boolean bound;

    private final Messenger replyMessenger = new Messenger(new Handler(Looper.getMainLooper()) {
        @Override public void handleMessage(Message msg) {
            if (msg.what != MSG_FRAME || !attached || root == null) return;
            Bundle b = msg.getData();
            if (b == null || !INSTANCE_ID.equals(b.getString("instance"))) return;
            RemoteViews rv = b.getParcelable("remote_views");
            if (rv == null) return;
            try {
                View inflated = rv.apply(ctx, root);
                root.removeAllViews();
                root.addView(inflated, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            } catch (RuntimeException e) {
                Log.w(TAG, "RemoteViews apply failed", e);
            }
        }
    });

    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = new Messenger(binder);
            sendSubscribe();
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            service = null;
        }
    };

    ExternalSplitHost(Context ctx, WindowManager windows, Callbacks callbacks) {
        this.ctx = ctx.getApplicationContext();
        this.windows = windows;
        this.callbacks = callbacks;
    }

    static boolean isInstalled(Context ctx) {
        if (ctx == null) return false;
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName(PKG, CLS));
            ResolveInfo ri = ctx.getPackageManager().resolveService(i, 0);
            return ri != null && ri.serviceInfo != null && ri.serviceInfo.exported && ri.serviceInfo.enabled;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    boolean isShowing() {
        return attached;
    }

    void show(int x, int y, int width, int height, boolean dark, boolean startHidden) {
        if (windows == null || !isInstalled(ctx)) {
            hide();
            return;
        }
        boolean themeChanged = (darkTheme != dark);
        darkTheme = dark;
        hidden = startHidden;

        if (!attached) {
            root = new SwipeHostFrame(ctx);
            root.setBackgroundColor(dark ? 0xff2f2e2d : 0xff525150);
            params = buildParams(x, y, width, height, startHidden);
            try {
                windows.addView(root, params);
                attached = true;
            } catch (RuntimeException e) {
                Log.w(TAG, "addView failed", e);
                root = null;
                params = null;
                return;
            }
            bindExternal();
        } else {
            if (root != null) root.setBackgroundColor(dark ? 0xff2f2e2d : 0xff525150);
            updateGeometry(x, y, width, height, startHidden);
            if (themeChanged && service != null) sendSubscribe();
        }
    }

    void setHidden(boolean hide) {
        if (!attached || root == null || params == null || windows == null) return;
        if (hidden == hide) return;
        hidden = hide;
        params.alpha = hide ? 0f : 1f;
        if (hide) params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try {
            windows.updateViewLayout(root, params);
        } catch (RuntimeException ignored) { }
    }

    void hide() {
        if (!attached && !bound) return;
        sendUnsubscribe();
        unbindExternal();
        if (attached && root != null && windows != null) {
            try { windows.removeViewImmediate(root); } catch (RuntimeException ignored) { }
        }
        attached = false;
        hidden = false;
        root = null;
        params = null;
    }

    private void updateGeometry(int x, int y, int width, int height, boolean startHidden) {
        if (!attached || root == null || params == null || windows == null) return;
        boolean changed = params.x != x || params.y != y || params.width != width || params.height != height
            || hidden != startHidden;
        if (!changed) return;
        params.x = x;
        params.y = y;
        params.width = width;
        params.height = height;
        hidden = startHidden;
        params.alpha = startHidden ? 0f : 1f;
        if (startHidden) params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try {
            windows.updateViewLayout(root, params);
        } catch (RuntimeException ignored) { }
    }

    private static WindowManager.LayoutParams buildParams(int x, int y, int w, int h, boolean hidden) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
            Math.max(1, w), Math.max(1, h),
            WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
                | (hidden ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0),
            PixelFormat.OPAQUE);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        p.x = x;
        p.y = y;
        p.alpha = hidden ? 0f : 1f;
        p.setTitle("K8HomeExternalSplit");
        return p;
    }

    private void bindExternal() {
        if (bound) return;
        Intent svc = new Intent();
        svc.setComponent(new ComponentName(PKG, CLS));
        try {
            bound = ctx.bindService(svc, conn, Context.BIND_AUTO_CREATE);
        } catch (RuntimeException e) {
            Log.w(TAG, "bindService failed", e);
            bound = false;
        }
    }

    private void unbindExternal() {
        if (!bound) return;
        try { ctx.unbindService(conn); } catch (RuntimeException ignored) { }
        bound = false;
        service = null;
    }

    private void sendSubscribe() {
        if (service == null) return;
        Message msg = Message.obtain(null, MSG_SUBSCRIBE);
        msg.replyTo = replyMessenger;
        Bundle b = new Bundle();
        b.putString("instance", INSTANCE_ID);
        b.putInt("version", 1);
        b.putString("theme", darkTheme ? "dark" : "light");
        msg.setData(b);
        try { service.send(msg); } catch (RemoteException ignored) { }
    }

    private void sendUnsubscribe() {
        if (service == null) return;
        Message msg = Message.obtain(null, MSG_UNSUBSCRIBE);
        Bundle b = new Bundle();
        b.putString("instance", INSTANCE_ID);
        msg.setData(b);
        try { service.send(msg); } catch (RemoteException ignored) { }
    }

    /**
     * Passes normal taps through to RemoteViews buttons, while capturing clear vertical swipes
     * (page flip) and left-edge right swipes (close split panel).
     */
    private final class SwipeHostFrame extends FrameLayout {
        private float downX, downY;
        private boolean consumed;

        SwipeHostFrame(Context c) {
            super(c);
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = ev.getX();
                downY = ev.getY();
                consumed = false;
                return false;
            }
            if (action == MotionEvent.ACTION_MOVE && !consumed) {
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (Math.abs(dy) > 54f && Math.abs(dy) > Math.abs(dx) * 1.4f) {
                    consumed = true;
                    final int delta = dy < 0f ? 1 : -1;
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (callbacks != null) callbacks.onStepPage(delta);
                        }
                    });
                    return true;
                }
                if (downX < 40f && dx > 48f && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                    consumed = true;
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (callbacks != null) callbacks.onCloseSplit();
                        }
                    });
                    return true;
                }
            }
            return consumed;
        }
    }
}
