package io.github.k8home;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * 켜질 때 덮는 한 장. 전엔 검정 → 남색 → 테두리 선 → 빈 카드 → 완성으로 네댓 번 바뀌어 버벅여 보였다(사용자 2026-12-30).
 * 순정 ccNC 처럼 뼈대(카드 모양·아이콘·이름)를 먼저 보이고, 웹·글꼴·지도가 다 준비되면 완성 화면으로 한 번만 바꾼다.
 * 뼈대는 지난번 홈 화면에서 바뀌는 값(시계·곡·주소·지도)을 지운 사진이라 배치·테마가 바뀐 때만 다시 만든다.
 */
final class BootCover extends View {
    private static final String TAG = "K8Boot";
    private static final String PREFS = "boot_cover";
    static final long FADE_MS = 400L;                 // 순정 홈 넘김과 같은 길이. res/anim/k8_boot_exit 와 같게
    private static final Object STORE = new Object(); // 저장과 읽기가 겹치지 않게

    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF dst = new RectF();
    private final long bornAt = SystemClock.elapsedRealtime();
    private Bitmap shot;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final WindowManager wm;
    private Panel panel;
    private WindowManager.LayoutParams panelParams;
    private boolean gone, revealing;

    BootCover(Context context, final boolean day) {
        super(context);
        wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        setBackgroundColor(0xFF000000);
        final Context app = context.getApplicationContext();
        Thread reader = new Thread(new Runnable() {
            @Override public void run() {
                final Bitmap b = read(app, day);
                if (b == null) return;
                // 아직 창에 붙기 전이라 View.post 는 KitKat 에서 사라진다.
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (gone || revealing) { b.recycle(); return; }
                        shot = b;
                        invalidate();
                        if (panel != null) panel.invalidate();
                    }
                });
            }
        }, "k8-boot-cover");
        reader.start();
    }

    boolean covering() { return !gone; }
    boolean fading() { return revealing && !gone; }
    long ageMs() { return SystemClock.elapsedRealtime() - bornAt; }

    @Override protected void onDraw(Canvas canvas) { drawShot(canvas, getWidth(), getHeight()); }

    private void drawShot(Canvas canvas, int w, int h) {
        if (shot == null) return;
        dst.set(0f, 0f, w, h);
        canvas.drawBitmap(shot, null, dst, paint);
    }

    @Override public boolean hasOverlappingRendering() { return false; }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ui.post(addPanel);
    }

    /**
     * 홈과 같은 창에 두면 투명도가 바뀔 때마다 웹까지 다시 그려 한 장에 80~100ms 가 걸렸다(가상 기기). 같은 그림을 별도 창에 올려 두고
     * 걷을 때는 창 관리자의 사라짐 애니메이션에 맡긴다: 앱은 그릴 것이 없고, 앱이 바빠도 전환은 끊기지 않는다.
     */
    private final Runnable addPanel = new Runnable() {
        @Override public void run() {
            if (gone || revealing || panel != null || getWindowToken() == null) return;
            Panel v = new Panel(getContext());
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, 0, 0,
                WindowManager.LayoutParams.TYPE_APPLICATION_SUB_PANEL,     // 넘김용 덮개 창(PANEL)보다 늘 위
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                    | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.OPAQUE);
            p.gravity = Gravity.TOP | Gravity.LEFT;
            p.token = getWindowToken();
            p.windowAnimations = R.style.K8BootCover;
            p.setTitle("K8BootCover");
            try {
                wm.addView(v, p);
                panel = v;
                panelParams = p;
            } catch (RuntimeException e) {
                Log.w(TAG, "panel failed: " + e);
            }
        }
    };

    private final class Panel extends View {
        private boolean shown;
        Panel(Context c) { super(c); }
        @Override protected void onDraw(Canvas canvas) {
            canvas.drawColor(0xFF000000);
            drawShot(canvas, getWidth(), getHeight());
            if (shown) return;
            shown = true;       // 이 창이 화면에 나온 다음 홈 창 안의 같은 그림은 걷는다(홈이 뒤에서 미리 다 그려지게)
            ui.postDelayed(new Runnable() {
                @Override public void run() { if (!gone) setCoverHidden(); }
            }, 50L);
        }
    }

    private void setCoverHidden() { setVisibility(INVISIBLE); }

    /** 완성 화면으로 한 번에 바꾼다. */
    void reveal(final String why, final Runnable done) {
        if (gone || revealing) return;
        revealing = true;
        final boolean smooth = panel != null && panel.shown;
        // 뒤의 홈(또는 넘김용 덮개에 올린 홈 그림)이 한 장 그려진 다음 걷는다.
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (gone) return;
                Log.i(TAG, "reveal (" + why + ") " + ageMs() + "ms skeleton=" + (shot != null) + " smooth=" + smooth);
                setCoverHidden();
                if (panel != null) panel.setVisibility(GONE);
                ui.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (gone) return;
                        drop("done");
                        if (done != null) done.run();
                    }
                }, smooth ? FADE_MS + 50L : 0L);
            }
        }, 32L);
    }

    /** 바로 치운다(다른 화면으로 가거나 손을 댔을 때). */
    void drop(String why) {
        if (gone) return;
        gone = true;
        ui.removeCallbacks(addPanel);
        setVisibility(GONE);
        if (panel != null) {
            try {
                if (!"done".equals(why)) {
                    panelParams.windowAnimations = 0;
                    wm.updateViewLayout(panel, panelParams);
                }
                wm.removeViewImmediate(panel);
            } catch (RuntimeException ignored) { }
            panel = null;
        }
        shot = null;            // 그리기 목록이 아직 쥐고 있을 수 있어 직접 지우지 않고 놓아 준다
        ui.post(new Runnable() {
            @Override public void run() {
                if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(BootCover.this);
            }
        });
        if (!"done".equals(why)) Log.i(TAG, "drop (" + why + ") " + ageMs() + "ms");
    }

    // ───────── 뼈대 사진 (1.0.256: 비압축 원본 RGB_565 mmap 직통 로드 — libjpeg CPU 디코드·scripts 경합 제거) ─────────

    private static final int RAW_MAGIC = 0x4B385235;   // "K8R5"
    private static final int RAW_HEADER = 16;

    private static File file(Context c, boolean day) { return new File(c.getFilesDir(), day ? "boot-day.r565" : "boot-night.r565"); }
    private static File legacyFile(Context c, boolean day) { return new File(c.getFilesDir(), day ? "boot-day.jpg" : "boot-night.jpg"); }

    private static Bitmap read(Context c, boolean day) {
        long t0 = SystemClock.uptimeMillis();
        synchronized (STORE) {
            File f = file(c, day);
            SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            if (!f.isFile() || !version(c).equals(p.getString("version", ""))) return null;
            Bitmap b = null;
            RandomAccessFile raf = null;
            FileChannel ch = null;
            try {
                raf = new RandomAccessFile(f, "r");
                ch = raf.getChannel();
                long size = ch.size();
                if (size > RAW_HEADER) {
                    ByteBuffer hdr = ByteBuffer.allocate(RAW_HEADER);
                    while (hdr.hasRemaining() && ch.read(hdr) >= 0) { }
                    hdr.flip();
                    if (hdr.remaining() == RAW_HEADER) {
                        int magic = hdr.getInt();
                        int w = hdr.getInt();
                        int h = hdr.getInt();
                        int flags = hdr.getInt();
                        long pixelBytes = (long) w * (long) h * 2L;
                        if (magic == RAW_MAGIC && flags == 0 && w >= 64 && w <= 4096 && h >= 64 && h <= 2048
                                && size == RAW_HEADER + pixelBytes) {
                            MappedByteBuffer map = ch.map(FileChannel.MapMode.READ_ONLY, RAW_HEADER, pixelBytes);
                            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
                            out.copyPixelsFromBuffer(map);
                            b = out;
                        }
                    }
                }
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                b = null;
            } finally {
                if (ch != null) { try { ch.close(); } catch (IOException ignored) { } }
                if (raf != null) { try { raf.close(); } catch (IOException ignored) { } }
            }
            if (b == null) f.delete();      // 깨진 파일: 지워야 다음에 새로 만든다
            else Log.i(TAG, "skeleton read " + (SystemClock.uptimeMillis() - t0) + "ms " + b.getWidth() + "x" + b.getHeight() + " r565");
            return b;
        }
    }

    private static String version(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    static boolean fresh(Context c, boolean day, String key) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return version(c).equals(p.getString("version", "")) && key.equals(p.getString(day ? "day" : "night", "")) && file(c, day).isFile();
    }

    /** 지금 홈 그림(자기 것)에서 바뀌는 값을 지워 비압축 RGB_565 로 저장한다. 그림은 여기서 지운다. */
    static void save(final Context context, final boolean day, final String key, final Bitmap full, final JSONArray masks) {
        final Context app = context.getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                long t0 = SystemClock.uptimeMillis();
                File out = file(app, day), tmp = new File(out.getPath() + ".tmp");
                boolean ok = false;
                Bitmap r565 = null;
                try {
                    for (int i = 0; i < masks.length(); i++) mask(full, masks.getJSONObject(i));
                    int w = full.getWidth(), h = full.getHeight();
                    r565 = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
                    Canvas rc = new Canvas(r565);
                    rc.drawBitmap(full, 0f, 0f, new Paint(Paint.DITHER_FLAG));
                    int pixelBytes = w * h * 2;
                    ByteBuffer buf = ByteBuffer.allocateDirect(RAW_HEADER + pixelBytes);
                    buf.putInt(RAW_MAGIC).putInt(w).putInt(h).putInt(0);
                    r565.copyPixelsToBuffer(buf);
                    buf.flip();
                    FileOutputStream os = new FileOutputStream(tmp);
                    try {
                        FileChannel ch = os.getChannel();
                        while (buf.hasRemaining()) ch.write(buf);
                        os.getFD().sync();
                        ok = true;
                    } finally { os.close(); }
                    synchronized (STORE) {
                        SharedPreferences p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                        SharedPreferences.Editor e = p.edit();
                        String v = version(app);
                        if (!v.equals(p.getString("version", ""))) { e.clear(); file(app, !day).delete(); }
                        legacyFile(app, true).delete();
                        legacyFile(app, false).delete();
                        ok = ok && tmp.renameTo(out);
                        if (ok) e.putString("version", v).putString(day ? "day" : "night", key).commit();
                    }
                    Log.i(TAG, "skeleton saved ok=" + ok + " " + (SystemClock.uptimeMillis() - t0) + "ms " + out.length() + "B r565");
                } catch (IOException | JSONException | RuntimeException | OutOfMemoryError e) {
                    Log.w(TAG, "skeleton save failed: " + e);
                } finally {
                    if (!ok) tmp.delete();
                    if (r565 != null) r565.recycle();
                    full.recycle();
                }
            }
        }, "k8-boot-save");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /** color 가 있으면 그 색 칸으로, 없으면 양옆 바탕을 이어 칠해 글자만 지운다. */
    private static void mask(Bitmap b, JSONObject m) throws JSONException {
        int l = Math.max(0, m.getInt("l")), t = Math.max(0, m.getInt("t"));
        int r = Math.min(b.getWidth(), m.getInt("r")), bt = Math.min(b.getHeight(), m.getInt("b"));
        if (r - l < 2 || bt - t < 2) return;
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        if (m.has("color")) {
            p.setColor(m.getInt("color") | 0xFF000000);
            float q = (float) m.optDouble("radius", 0);
            Path path = new Path();
            path.addRoundRect(new RectF(l, t, r, bt), new float[] {q, q, q, q, 0, 0, 0, 0}, Path.Direction.CW);
            c.drawPath(path, p);
            return;
        }
        // 1.0.258: 10:00 AM·12:38 PM 등 넓은 시각이 화면 우측 끝에 맞닿을 때 글자 끝 픽셀을 배경으로 오샘플링하지 않도록 반대편 배경색으로 폴백한다.
        boolean touchLeft = l <= 0 && r < b.getWidth();
        boolean touchRight = r >= b.getWidth() && l > 0;
        int lx = Math.max(0, l - 1), rx = Math.min(b.getWidth() - 1, r);
        for (int y = t; y < bt; y++) {
            int a = touchLeft ? b.getPixel(rx, y) : b.getPixel(lx, y);
            int z = touchRight ? a : b.getPixel(rx, y);
            if (a == z) { p.setShader(null); p.setColor(a); }
            else p.setShader(new LinearGradient(l, 0, r, 0, a, z, Shader.TileMode.CLAMP));
            c.drawRect(l, y, r, y + 1, p);
        }
    }
}
