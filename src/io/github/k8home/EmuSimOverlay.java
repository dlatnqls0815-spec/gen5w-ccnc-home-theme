package io.github.k8home;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 1.0.189: Emulator-only (ro.kernel.qemu=1) interactive preview overlay driven by
 * D:\AVN5W\k8-sim-panel.py via `am broadcast -a io.github.k8home.EMU_SIM_EVENT`.
 * Completely inert (returns null, zero receivers, zero views) on real vehicles.
 */
final class EmuSimOverlay {
    static final String ACTION = "io.github.k8home.EMU_SIM_EVENT";
    private static final long DISPLAY_MS = 5000L;

    private final Activity activity;
    private final FrameLayout root;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout host;
    private LinearLayout card;
    private volatile long timerStart;
    private final Runnable hideTask = new Runnable() {
        @Override public void run() { hideNow(); }
    };
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null || !ACTION.equals(intent.getAction())) return;
            handleIntent(intent);
        }
    };

    private EmuSimOverlay(Activity activity, FrameLayout root) {
        this.activity = activity;
        this.root = root;
        this.host = new FrameLayout(activity);
        this.host.setClickable(false);
        this.host.setFocusable(false);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(592, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        lp.topMargin = 95;
        lp.rightMargin = 24;
        root.addView(host, lp);
        activity.registerReceiver(receiver, new IntentFilter(ACTION));
    }

    static boolean isQemuEmulator() {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Object v = sp.getMethod("get", String.class, String.class).invoke(null, "ro.kernel.qemu", "0");
            return "1".equals(v);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static EmuSimOverlay attachIfEmulator(Activity activity, FrameLayout root) {
        if (activity == null || root == null || !isQemuEmulator()) return null;
        try {
            return new EmuSimOverlay(activity, root);
        } catch (Throwable ignored) {
            return null;
        }
    }

    void release() {
        ui.removeCallbacks(hideTask);
        try { activity.unregisterReceiver(receiver); } catch (Throwable ignored) { }
        try {
            if (host != null && host.getParent() == root) root.removeView(host);
        } catch (Throwable ignored) { }
        host = null;
        card = null;
    }

    private void hideNow() {
        ui.removeCallbacks(hideTask);
        if (host != null) host.removeAllViews();
        card = null;
        timerStart = 0;
    }

    private void handleIntent(final Intent intent) {
        final String kind = intent.getStringExtra("kind");
        if (kind == null) return;
        if ("ergo".equals(kind)) {
            final int mode = intent.getIntExtra("mode", 1);
            if (intent.getBooleanExtra("stock_inject", false) && tryInjectStockSeatStatus(21, mode)) {
                return;
            }
            ui.post(new Runnable() {
                @Override public void run() {
                    showErgoBanner(Math.max(0, Math.min(3, mode - 1)));
                }
            });
            return;
        }
        if ("seat".equals(kind) && intent.getBooleanExtra("stock_inject", false)) {
            String side = intent.getStringExtra("side");
            String action = intent.getStringExtra("action");
            if (!"warn".equals(action)) {
                // SeatPositionSplitStatus: mIsSeatOsdDisplay=20 -> SplitScreenViewSeatPosition
                // mSeatPosition: relaxation / seat position code (13=relax up, 14=relax down; passenger/driver)
                int posCode = "return".equals(action) ? 14 : 13;
                if ("passenger".equals(side)) posCode = "return".equals(action) ? 16 : 15;
                if (tryInjectStockSeatStatus(20, posCode)) return;
            }
        }
        ui.post(new Runnable() {
            @Override public void run() {
                if ("seat".equals(kind)) {
                    String side = intent.getStringExtra("side");
                    String action = intent.getStringExtra("action");
                    String title = "passenger".equals(side) ? "동승석" : "운전석";
                    String body = "무중력 시트 (릴렉션 컴포트) 작동 중";
                    if ("return".equals(action)) body = "무중력 시트 원위치 복귀 중";
                    else if ("warn".equals(action)) {
                        title = "시트 안내";
                        body = "뒷좌석에 공간이 충분한지 확인 후 스위치를 다시 누르십시오.";
                    }
                    showTextBanner(title, body, true);
                } else if ("air".equals(kind)) {
                    int state = intent.getIntExtra("state", 1);
                    String body = state == 2 ? "공기청정모드가 종료되었습니다."
                        : (state == 3 ? "실내 미세먼지 농도가 증가하여 공기청정모드가 실행되었습니다." : "공기청정모드가 실행되었습니다.");
                    showTextBanner("공조", body, false);
                } else if ("tunnel".equals(kind)) {
                    showTextBanner("공조", "쾌적한 실내 환경을 위해 외부 공기를 차단합니다.", false);
                } else if ("climate".equals(kind)) {
                    float drv = intent.getFloatExtra("drv_temp", 22.0f);
                    float psg = intent.getFloatExtra("psg_temp", 22.0f);
                    int blower = intent.getIntExtra("blower", 3);
                    boolean auto = intent.getIntExtra("auto", 1) != 0;
                    boolean recirc = intent.getIntExtra("recirc", 0) != 0;
                    String body = String.format(java.util.Locale.US, "운전석 %.1f° · 조수석 %.1f° · 풍량 %d단 · %s · %s",
                        drv, psg, blower, auto ? "AUTO" : "수동", recirc ? "내기" : "외기");
                    showTextBanner("공조", body, false);
                }
            }
        });
    }

    /**
     * Emulator-only (ro.kernel.qemu=1): injects SeatPositionSplitStatus directly into stock
     * RightScreenHome via SplitScreenManager.updateSeatPositionSplitStatus() so real stock
     * Ergo/Relaxation OSD can be triggered and tested on D:\AVN5W.
     */
    private boolean tryInjectStockSeatStatus(int osdDisplay, int seatPosition) {
        if (!isQemuEmulator()) return false;
        try {
            Class<?> spsCls = Class.forName("com.hkmc.splitaidl.SeatPositionSplitStatus");
            Object status = spsCls.getDeclaredConstructor().newInstance();
            try { java.lang.reflect.Field f = spsCls.getField("mIsSeatOsdDisplay"); f.setInt(status, osdDisplay); }
            catch (Throwable ignored) {
                java.lang.reflect.Field f = spsCls.getDeclaredField("mIsSeatOsdDisplay"); f.setAccessible(true); f.setInt(status, osdDisplay);
            }
            try { java.lang.reflect.Field f = spsCls.getField("mSeatPosition"); f.setInt(status, seatPosition); }
            catch (Throwable ignored) {
                java.lang.reflect.Field f = spsCls.getDeclaredField("mSeatPosition"); f.setAccessible(true); f.setInt(status, seatPosition);
            }
            Object mgr = MediaKeys.splitScreenManager(activity);
            if (mgr == null) return false;
            java.lang.reflect.Method m = mgr.getClass().getMethod("updateSeatPositionSplitStatus", spsCls);
            m.invoke(mgr, status);
            android.util.Log.i("K8EmuSim", "Injected stock SeatPositionSplitStatus display=" + osdDisplay + " pos=" + seatPosition);
            return true;
        } catch (Throwable t) {
            android.util.Log.w("K8EmuSim", "Stock SeatPositionSplitStatus inject fallback: " + t);
            return false;
        }
    }

    private LinearLayout createCardShell() {
        timerStart = SystemClock.elapsedRealtime();
        LinearLayout box = new LinearLayout(activity) {
            final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void dispatchDraw(Canvas canvas) {
                super.dispatchDraw(canvas);
                long elapsed = SystemClock.elapsedRealtime() - timerStart;
                float frac = Math.max(0f, Math.min(1f, 1f - (float) elapsed / (float) DISPLAY_MS));
                tp.setColor(0xFF38BDF8);
                canvas.drawRect(0, getHeight() - 6, getWidth() * frac, getHeight(), tp);
                if (elapsed < DISPLAY_MS + 100L) postInvalidateDelayed(60L);
            }
        };
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(26, 20, 26, 26);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF522262E);
        bg.setCornerRadius(20f);
        bg.setStroke(1, 0x22FFFFFF);
        box.setBackground(bg);
        return box;
    }

    private View makeIcon(final boolean seatIcon) {
        View v = new View(activity) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            final Path path = new Path();
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                float w = getWidth(), h = getHeight();
                p.setColor(0xFF38BDF8);
                if (seatIcon) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeCap(Paint.Cap.ROUND);
                    p.setStrokeJoin(Paint.Join.ROUND);
                    p.setStrokeWidth(3.4f);
                    canvas.drawCircle(w * 0.30f, h * 0.24f, w * 0.08f, p);
                    path.reset();
                    path.moveTo(w * 0.24f, h * 0.40f);
                    path.lineTo(w * 0.42f, h * 0.66f);
                    path.lineTo(w * 0.72f, h * 0.66f);
                    path.lineTo(w * 0.84f, h * 0.80f);
                    canvas.drawPath(path, p);
                } else {
                    p.setStyle(Paint.Style.FILL);
                    float sx = w / 24f, sy = h / 24f;
                    canvas.drawCircle(8 * sx, 9 * sy, 4 * sx, p);
                    canvas.drawCircle(17 * sx, 11 * sy, 2 * sx, p);
                    canvas.drawCircle(13 * sx, 17 * sy, 3 * sx, p);
                }
            }
        };
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(52, 52);
        lp.rightMargin = 20;
        v.setLayoutParams(lp);
        return v;
    }

    private void showErgoBanner(int activeIdx) {
        if (host == null) return;
        LinearLayout box = createCardShell();
        box.addView(makeIcon(true));
        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);

        TextView sub = new TextView(activity);
        sub.setText("에르고 모션 시트");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20);
        sub.setTextColor(0xFF94A3B8);
        col.addView(sub);

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = 10;
        String[] labels = { "골반", "허리", "전신", "꺼짐" };
        for (int i = 0; i < 4; i++) {
            TextView tv = new TextView(activity);
            tv.setText(labels[i]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, 22);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setPadding(0, 10, 0, 10);
            GradientDrawable pbg = new GradientDrawable();
            pbg.setCornerRadius(12f);
            if (i == activeIdx) {
                pbg.setColor(0xFF38BDF8);
                tv.setTextColor(0xFF081018);
            } else {
                pbg.setColor(0x18FFFFFF);
                tv.setTextColor(0xFF94A3B8);
            }
            tv.setBackground(pbg);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) plp.leftMargin = 8;
            row.addView(tv, plp);
        }
        col.addView(row, rlp);
        box.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        presentCard(box);
    }

    private void showTextBanner(String title, String body, boolean seatIcon) {
        if (host == null) return;
        LinearLayout box = createCardShell();
        box.addView(makeIcon(seatIcon));
        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);

        TextView sub = new TextView(activity);
        sub.setText(title);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20);
        sub.setTextColor(0xFF94A3B8);
        col.addView(sub);

        TextView msg = new TextView(activity);
        msg.setText(body);
        msg.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26);
        msg.setTextColor(Color.WHITE);
        msg.setMaxLines(2);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = 5;
        col.addView(msg, mlp);

        box.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        presentCard(box);
    }

    private void presentCard(LinearLayout box) {
        ui.removeCallbacks(hideTask);
        host.removeAllViews();
        card = box;
        host.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        host.bringToFront();
        ui.postDelayed(hideTask, DISPLAY_MS);
    }
}
