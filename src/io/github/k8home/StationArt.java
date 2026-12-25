package io.github.k8home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.util.Base64;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 1.0.157(이슈 #21): 편성표 그림이 없는 방송(TBC·TBN·EBS·CBS·종교 방송 등)의 앨범 칸 그림. 순정 라디오의 방송국 로고, 없으면
 * 방송국 이름을 쓴 그림을 만든다. 홈·하단바·모서리가 MediaCoverController 로 같은 것을 쓴다. 이름 없는 주파수에는 만들지 않는다.
 */
final class StationArt {
    private StationArt() {}

    interface Callback { void done(String image); }

    private static final String TAG = "K8Radio", PREFIX = "data:image/jpeg;base64,";
    private static final int SIZE = 320;
    private static final Map<String, String> CACHE = new LinkedHashMap<String, String>(8, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) { return size() > 12; }
    };
    private static Handler worker;
    private static StockRadio radio;

    static boolean isRadio(String source) { return "fm".equals(source) || "am".equals(source) || "radio".equals(source); }

    /** "TBC 드림FM [대구]" → "TBC 드림FM". 주파수만 있으면 "". */
    static String nameOf(StockMedia media) {
        String s = RadioSchedule.stationNameOf(media);
        if (s.isEmpty() || !RadioSchedule.isStationName(s)) return "";
        return s.replaceAll("\\s*\\[[^\\]]*\\]\\s*$", "").trim();
    }

    static synchronized String peek(String name) { return CACHE.get(name); }

    static synchronized void trimMemory(int level) {
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) CACHE.clear();
        else {
            java.util.Iterator<Map.Entry<String, String>> it = CACHE.entrySet().iterator();
            while (CACHE.size() > 4 && it.hasNext()) { it.next(); it.remove(); }
        }
        if (radio != null) radio.trimMemory(level);
    }

    static synchronized void load(Context context, final String name, final Callback callback) {
        final Context app = context.getApplicationContext();
        if (worker == null) {
            HandlerThread t = new HandlerThread("k8home-station-art", Process.THREAD_PRIORITY_BACKGROUND);
            t.start();
            worker = new Handler(t.getLooper());
        }
        worker.post(new Runnable() {
            @Override public void run() {
                String image = peek(name);
                if (image == null) {
                    try { image = draw(app, name); } catch (RuntimeException | OutOfMemoryError e) { Log.w(TAG, "station art: " + e); }
                    if (image == null) return;
                    synchronized (StationArt.class) { CACHE.put(name, image); }
                }
                callback.done(image);
            }
        });
    }

    private static String draw(Context app, String name) {
        if (radio == null) radio = new StockRadio(app);
        byte[] png = radio.logoBytes(radio.logo(name));
        Bitmap logo = png == null ? null : BitmapFactory.decodeByteArray(png, 0, png.length);
        Bitmap out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        p.setShader(new LinearGradient(0, 0, SIZE, SIZE, 0xff36465c, 0xff18202c, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, SIZE, SIZE, p);
        p.setShader(null);
        if (logo != null && logo.getWidth() > 1) {
            float s = Math.min(SIZE * .8f / logo.getWidth(), SIZE * .8f / logo.getHeight());
            float w = logo.getWidth() * s, h = logo.getHeight() * s;
            c.drawBitmap(logo, null, new RectF((SIZE - w) / 2, (SIZE - h) / 2, (SIZE + w) / 2, (SIZE + h) / 2), p);
            logo.recycle();
        } else {
            drawName(c, p, name);
        }
        ByteArrayOutputStream jpg = new ByteArrayOutputStream(16384);
        out.compress(Bitmap.CompressFormat.JPEG, 88, jpg);
        out.recycle();
        Log.i(TAG, "station art '" + name + "' " + (logo != null ? "stock logo" : "name") + " " + jpg.size() / 1024 + "KB");
        return PREFIX + Base64.encodeToString(jpg.toByteArray(), Base64.NO_WRAP);
    }

    /** 위에 전파 무늬, 아래에 이름 한두 줄(칸을 넘지 않게 글자 크기를 맞춘다). */
    private static void drawName(Canvas c, Paint p, String name) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(9f);
        p.setColor(0xff4fb8e8);
        for (int i = 1; i <= 2; i++) {
            float r = 24f * i + 4f;
            RectF box = new RectF(160 - r, 86 - r, 160 + r, 86 + r);
            c.drawArc(box, -42, 84, false, p);
            c.drawArc(box, 138, 84, false, p);
        }
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(160, 86, 11, p);
        p.setColor(Color.WHITE);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        int gap = name.indexOf(' ');
        String first = gap > 0 ? name.substring(0, gap) : name, rest = gap > 0 ? name.substring(gap + 1).trim() : "";
        fit(p, first, rest.isEmpty() ? 74f : 80f);
        c.drawText(first, 160, rest.isEmpty() ? 232 : 214, p);
        if (rest.isEmpty()) return;
        p.setColor(0xffcfd9e6);
        fit(p, rest, 46f);
        c.drawText(rest, 160, 276, p);
    }

    private static void fit(Paint p, String text, float size) {
        p.setTextSize(size);
        float w = p.measureText(text);
        if (w > SIZE - 36f) p.setTextSize(size * (SIZE - 36f) / w);
    }
}
