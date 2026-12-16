package io.github.k8home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 1.0.56(시험) 홈 지도 칸을 순정 3D 대신 직접 그리는 주행 방향 2D 지도(ccNC 색: 청록 경로선·흰 진행 화살표).
 * 위치·방향 = 순정 GPS 방송(StockRoute), 도로·건물·이름 = OSM 자료(Map2dData), 경로선 = 순정 다음 회전으로 어림(Map2dRoute).
 *
 * 그리기: 작업 스레드가 차 둘레를 북쪽 위로 큰 그림(base, RGB_565) 한 장에 미리 그려 두고, 화면은 매 프레임 그 그림을
 * 차 위치·방향만큼 옮기고 돌려 붙인다(가벼움). 차가 그림 가장자리에 가까워지거나 축척·주야간이 바뀌면 새로 그린다.
 * 글자(건물·장소·도로 이름)는 매 프레임 바로 세워 그린다.
 */
final class Map2dView extends View {
    interface Listener {
        void readyChanged(boolean ready);
    }

    private static final String TAG = "K8Map2d";
    private static final float CAR_Y = 0.66f;
    /** 글자·차 표시 크기 기준: 화면 높이(차 720px). 지도 칸 높이로 잡으면 카드 크기에 따라 너무 작아진다. */
    private float unit() {
        return Math.max(480, getResources().getDisplayMetrics().heightPixels) / 720f;
    }
    private static final int MAX_TILES = 24;

    private final Listener listener;
    private final HandlerThread thread;
    private final Handler worker;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private volatile Map2dData data;
    private boolean day;
    private int speed = -1;
    private boolean active;

    // 위치(단위 좌표)·방향 보간
    private boolean hasFix;
    private double fromX, fromY, toX, toY;
    private float fromH, toH;
    private long fromT, toT, lastFixAt;

    // 축척(px/m)
    private float targetPpm = 2.0f, zoomFrom = 2.0f;
    private long zoomAt;
    private static final long ZOOM_MS = 700;

    // 회전 안내 → 경로선
    private int[] turns;
    private Map2dRoute.Result route;
    private double routeCx, routeCy;
    private Path routePath, turnArrow;
    private float[] chevrons;   // x, y, 각도 번갈아(base 좌표)
    private Base routeBase;

    private volatile Base base;
    private Bitmap spare;
    private boolean spareFree;
    private boolean rendering, readySent;
    private long renderStartedAt;

    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path carPath = new Path();
    private final List<RectF> placed = new ArrayList<RectF>();

    // ---- 색(docs/map2d-concept.html 과 같은 계열) ----
    static final class Pal {
        int land, forest, park, water, bldg, bldgEdge, rail, ink, haloC, roadInk, hospital, parkInk, station, note;
        final int[] casing = new int[8], fill = new int[8];
    }

    private static final Pal DAY = palette(true), NIGHT = palette(false);

    static Pal pal(boolean day) { return day ? DAY : NIGHT; }

    private static Pal palette(boolean day) {
        Pal p = new Pal();
        if (day) {
            p.land = 0xFFECEAE6; p.forest = 0xFFDCE8D5; p.park = 0xFFB9E2C7; p.water = 0xFF8BD1F0;
            p.bldg = 0xFFCED9E5; p.bldgEdge = 0xFFB6C7D8; p.rail = 0xFFB3BBC6;
            int[] cas = {0xFFAFBBCA, 0xFFB5C0CE, 0xFFBEC8D4, 0xFFBEC8D4, 0xFFC4CDD8, 0xFFCBD4DF, 0xFFD2D9E2, 0xFFD6DCE4};
            int[] fil = {0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFBFDFF, 0xFFF7F9FC, 0xFFF4F6F9};
            System.arraycopy(cas, 0, p.casing, 0, 8);
            System.arraycopy(fil, 0, p.fill, 0, 8);
            p.ink = 0xFF364860; p.haloC = 0xFFF7F9FC; p.roadInk = 0xFF607488; p.hospital = 0xFFA74448;
            p.parkInk = 0xFF207953; p.station = 0xFF2F5FA8; p.note = 0xFF607488;
        } else {
            p.land = 0xFF171F2A; p.forest = 0xFF1A2829; p.park = 0xFF224D46; p.water = 0xFF275574;
            p.bldg = 0xFF3F4C63; p.bldgEdge = 0xFF4A5871; p.rail = 0xFF2E3848;
            int[] cas = {0xFF10161F, 0xFF121822, 0xFF141B26, 0xFF141B26, 0xFF161E2A, 0xFF1C2433, 0xFF1D2534, 0xFF1D2534};
            int[] fil = {0xFF66768F, 0xFF617089, 0xFF56647A, 0xFF525F75, 0xFF4C596E, 0xFF434F63, 0xFF3A4659, 0xFF354052};
            System.arraycopy(cas, 0, p.casing, 0, 8);
            System.arraycopy(fil, 0, p.fill, 0, 8);
            p.ink = 0xFFE5ECFB; p.haloC = 0xFF1A2433; p.roadInk = 0xFFD2DBEA; p.hospital = 0xFFFFADA9;
            p.parkInk = 0xFFA6E4CB; p.station = 0xFF9CC4FF; p.note = 0xFF9AA8BA;
        }
        return p;
    }

    /** 도로 등급별 폭(m)·최소 px. */
    private static final float[] ROAD_M = {20f, 18f, 15f, 13f, 11f, 7.5f, 5f, 3.5f};
    private static final float[] ROAD_MIN = {5f, 5f, 4f, 4f, 3.5f, 3f, 2.2f, 1.6f};

    private static final class Label {
        int x, y, kind, prio;
        String text;
        float width;
    }

    private static final class RoadLabel {
        int[] pts;
        String text;
        float width;
        int cls;
    }

    private static final class Base {
        Bitmap bmp;
        double ax, ay, scale, mpu;
        float ppm;
        boolean day;
        int size, tiles;
        Label[] labels;
        RoadLabel[] roads;
        Map2dRoute.Graph graph;
    }

    // 작업 스레드 전용
    private final LinkedHashMap<Long, Map2dData.Tile> cache = new LinkedHashMap<Long, Map2dData.Tile>(32, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, Map2dData.Tile> e) { return size() > MAX_TILES; }
    };

    Map2dView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        thread = new HandlerThread("k8-map2d");
        thread.start();
        worker = new Handler(thread.getLooper());
        halo.setStyle(Paint.Style.STROKE);
        halo.setStrokeJoin(Paint.Join.ROUND);
        halo.setTextAlign(Paint.Align.CENTER);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
    }

    // ---------------------------------------------------------------- 바깥에서 부르는 것(UI 스레드)

    void setData(Map2dData d) {
        Map2dData old = data;
        if (old == d) return;
        data = d;
        worker.post(new Runnable() {
            @Override public void run() { cache.clear(); }
        });
        base = null;
        readySent = false;
        if (old != null) {
            final Map2dData closing = old;
            worker.post(new Runnable() {
                @Override public void run() { closing.close(); }
            });
        }
        invalidate();
    }

    boolean hasData() { return data != null; }

    void setActive(boolean on) {
        active = on;
        if (on) invalidate();
    }

    void setDay(boolean d) {
        if (day == d) return;
        day = d;
        invalidate();
    }

    /** 차속으로 축척 3단계(가까이 2.0 · 중간 1.4 · 멀리 0.95 px/m). 올라갈 때 50·90, 내려올 때 40·80 km/h. */
    void setSpeed(int kmh) {
        speed = kmh;
        if (kmh < 0) return;
        float want;
        if (targetPpm >= 2.0f) want = kmh >= 90 ? 0.95f : kmh >= 50 ? 1.4f : 2.0f;
        else if (targetPpm >= 1.4f) want = kmh >= 90 ? 0.95f : kmh < 40 ? 2.0f : 1.4f;
        else want = kmh < 40 ? 2.0f : kmh < 80 ? 1.4f : 0.95f;
        if (want != targetPpm) {
            zoomFrom = shownPpm(SystemClock.uptimeMillis());
            zoomAt = SystemClock.uptimeMillis();
            targetPpm = want;
            invalidate();
        }
    }

    /** 순정 GPS(위도·경도·방향 0~359, 북쪽 0 시계방향). */
    void setFix(double lat, double lon, int heading) {
        long now = SystemClock.uptimeMillis();
        double x = Map2dData.unitX(lon), y = Map2dData.unitY(lat);
        double mpu = Map2dData.metersPerUnit(lat);
        if (!hasFix || Math.hypot(x - toX, y - toY) * mpu > 500) {
            fromX = toX = x;
            fromY = toY = y;
            fromH = toH = heading;
            fromT = toT = now;
            hasFix = true;
        } else {
            double[] cur = position(now);
            float curH = headingAt(now);
            boolean moved = Math.hypot(x - toX, y - toY) * mpu > 1.5;
            fromX = cur[0];
            fromY = cur[1];
            fromH = curH;
            toX = x;
            toY = y;
            if (moved || speed > 3) toH = curH + Map2dRoute.angleDiff(heading, curH);
            else toH = curH;
            long gap = lastFixAt == 0 ? 1000 : Math.max(250, Math.min(1500, now - lastFixAt));
            fromT = now;
            toT = now + gap;
        }
        lastFixAt = now;
        retrace();
        invalidate();
    }

    /** 순정 다음 회전 종류(MapMotionView.TURN_*)·m 와 그다음 회전(첫 회전 뒤로부터 m). 없으면 -1. */
    void setTurns(int kind, int meters, int kind2, int meters2) {
        int[] next = kind <= MapMotionView.TURN_NONE || meters < 0 ? null
            : kind2 <= MapMotionView.TURN_NONE || meters2 < 0 ? new int[] {kind, meters}
            : new int[] {kind, meters, kind2, meters2};
        if (Arrays.equals(next, turns)) return;
        turns = next;
        retrace();
        invalidate();
    }

    void release() {
        worker.removeCallbacksAndMessages(null);
        final Map2dData d = data;
        data = null;
        worker.post(new Runnable() {
            @Override public void run() {
                cache.clear();
                if (d != null) d.close();
                thread.quit();
            }
        });
    }

    /** 홈 복귀 때 보여 줄 작은 사진(순정 지도의 captureSnapshot 과 같은 쓰임). */
    Bitmap captureSnapshot(int width) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0 || base == null) return null;
        int sh = Math.max(1, Math.round(h * (width / (float) w)));
        Bitmap out = Bitmap.createBitmap(width, sh, Bitmap.Config.RGB_565);
        Canvas c = new Canvas(out);
        c.scale(width / (float) w, width / (float) w);
        drawMap(c, SystemClock.uptimeMillis(), false);
        return out;
    }

    // ---------------------------------------------------------------- 보간

    private double[] position(long now) {
        if (now >= toT || toT <= fromT) return new double[] {toX, toY};
        double t = (now - fromT) / (double) (toT - fromT);
        return new double[] {fromX + (toX - fromX) * t, fromY + (toY - fromY) * t};
    }

    private float headingAt(long now) {
        if (now >= toT || toT <= fromT) return toH;
        float t = (now - fromT) / (float) (toT - fromT);
        return fromH + (toH - fromH) * t;
    }

    private float shownPpm(long now) {
        if (now - zoomAt >= ZOOM_MS) return targetPpm;
        float t = (now - zoomAt) / (float) ZOOM_MS;
        t = 1 - (1 - t) * (1 - t);
        return zoomFrom + (targetPpm - zoomFrom) * t;
    }

    // ---------------------------------------------------------------- 그리기(UI)

    @Override protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        boolean moving = drawMap(canvas, now, true);
        if (active && moving) postInvalidateOnAnimation();
    }

    /** 돌려줌: 아직 움직이는 중(다음 프레임 필요). */
    private boolean drawMap(Canvas canvas, long now, boolean live) {
        int w = getWidth(), h = getHeight();
        Pal pal = pal(day);
        canvas.drawColor(pal.land);
        Base b = base;
        if (live && b != null) spareFree = true;
        if (data == null || !hasFix || b == null) {
            if (live) {
                if (data != null && hasFix) requestRender(now);
                note(canvas, pal, w, h, data == null ? "지도 자료 없음" : !hasFix ? "위치 기다리는 중" : "지도 그리는 중");
            }
            return false;
        }
        double[] pos = position(now);
        float hd = headingAt(now);
        float ppm = shownPpm(now);
        double scaleNow = ppm * b.mpu;
        float ratio = (float) (scaleNow / b.scale);
        float carX = w * 0.5f, carY = h * CAR_Y;
        float bx = (float) ((pos[0] - b.ax) * b.scale + b.size / 2.0);
        float by = (float) ((pos[1] - b.ay) * b.scale + b.size / 2.0);

        canvas.save();
        canvas.translate(carX, carY);
        canvas.rotate(-hd);
        canvas.scale(ratio, ratio);
        canvas.translate(-bx, -by);
        canvas.drawBitmap(b.bmp, 0, 0, bmpPaint);
        drawRoute(canvas, b, ratio);
        canvas.restore();

        drawLabels(canvas, b, pal, pos, hd, scaleNow, carX, carY, w, h);
        drawCar(canvas, carX, carY, h);
        text.setTypeface(Typeface.DEFAULT);
        text.setTextSize(11f * unit());
        text.setColor(pal.note);
        text.setAlpha(170);
        text.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("© OpenStreetMap", w - h * 0.02f, h - h * 0.02f, text);
        text.setAlpha(255);
        if (b.tiles == 0) note(canvas, pal, w, h, "이 지역 지도 자료 없음");

        if (live) {
            float reach = (float) Math.hypot(Math.max(carX, w - carX), Math.max(carY, h - carY));
            float fromAnchor = (float) (Math.hypot(pos[0] - b.ax, pos[1] - b.ay) * scaleNow);
            boolean stale = b.day != day || Math.abs(b.ppm - targetPpm) > 0.01f
                || fromAnchor + reach > b.size / 2f * ratio - 24;
            if (stale) requestRender(now);
        }
        return now < toT || now - zoomAt < ZOOM_MS;
    }

    private void note(Canvas canvas, Pal pal, int w, int h, String msg) {
        text.setTypeface(Typeface.DEFAULT);
        text.setTextSize(18f * unit());
        text.setColor(pal.note);
        text.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(msg, w / 2f, h * 0.18f, text);
    }

    private void drawCar(Canvas canvas, float x, float y, int h) {
        float r = 17f * unit();
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(0x55091930);
        canvas.drawCircle(x, y + r * 0.12f, r * 1.12f, fill);
        fill.setColor(0xFF197675);
        canvas.drawCircle(x, y, r, fill);
        fill.setColor(0xFFF6F9FA);
        canvas.drawCircle(x, y, r * 0.88f, fill);
        carPath.reset();
        carPath.moveTo(x, y - r * 0.67f);
        carPath.lineTo(x + r * 0.56f, y + r * 0.5f);
        carPath.lineTo(x, y + r * 0.28f);
        carPath.lineTo(x - r * 0.56f, y + r * 0.5f);
        carPath.close();
        fill.setColor(0xFF197675);
        canvas.drawPath(carPath, fill);
    }

    private void drawRoute(Canvas canvas, Base b, float ratio) {
        if (route == null) return;
        if (routeBase != b || routePath == null) buildRoutePaths(b);
        if (routePath == null) return;
        float wpx = Math.max(7f, Math.min(16f, 9f * b.ppm));
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setColor(0xFF267880);
        stroke.setStrokeWidth(wpx + 4f);
        canvas.drawPath(routePath, stroke);
        stroke.setColor(0xFF38A3AD);
        stroke.setStrokeWidth(wpx);
        canvas.drawPath(routePath, stroke);
        // 진행 방향 작은 흰 화살표(꺾쇠)
        if (chevrons != null) {
            stroke.setColor(0xFFFFFFFF);
            stroke.setStrokeWidth(Math.max(1.6f, wpx * 0.2f));
            float s = wpx * 0.3f;
            for (int i = 0; i + 2 < chevrons.length; i += 3) {
                canvas.save();
                canvas.translate(chevrons[i], chevrons[i + 1]);
                canvas.rotate(chevrons[i + 2]);
                canvas.drawLine(-s, -s, 0, 0, stroke);
                canvas.drawLine(0, 0, -s, s, stroke);
                canvas.restore();
            }
        }
        if (turnArrow != null) {
            stroke.setColor(0xFF354550);
            stroke.setStrokeWidth(wpx * 0.62f + 3f);
            canvas.drawPath(turnArrow, stroke);
            stroke.setColor(0xFFFFFFFF);
            stroke.setStrokeWidth(wpx * 0.62f);
            canvas.drawPath(turnArrow, stroke);
        }
    }

    private void buildRoutePaths(Base b) {
        routeBase = b;
        routePath = null;
        turnArrow = null;
        chevrons = null;
        Map2dRoute.Result r = route;
        if (r == null) return;
        float[] p = r.pts;
        int n = p.length / 2;
        float[] bp = new float[p.length];
        double off = b.size / 2.0;
        for (int i = 0; i < n; i++) {
            bp[i * 2] = (float) ((routeCx + p[i * 2] - b.ax) * b.scale + off);
            bp[i * 2 + 1] = (float) ((routeCy + p[i * 2 + 1] - b.ay) * b.scale + off);
        }
        Path path = new Path();
        path.moveTo(bp[0], bp[1]);
        for (int i = 1; i < n; i++) path.lineTo(bp[i * 2], bp[i * 2 + 1]);
        routePath = path;
        // 꺾쇠: 70px 마다
        List<Float> ch = new ArrayList<Float>();
        float step = 70f, acc = 40f;
        for (int i = 1; i < n; i++) {
            float x0 = bp[i * 2 - 2], y0 = bp[i * 2 - 1], x1 = bp[i * 2], y1 = bp[i * 2 + 1];
            float seg = (float) Math.hypot(x1 - x0, y1 - y0);
            if (seg <= 0) continue;
            float ang = (float) Math.toDegrees(Math.atan2(y1 - y0, x1 - x0));
            while (acc <= seg) {
                float t = acc / seg;
                ch.add(x0 + (x1 - x0) * t);
                ch.add(y0 + (y1 - y0) * t);
                ch.add(ang);
                acc += step;
            }
            acc -= seg;
        }
        chevrons = new float[ch.size()];
        for (int i = 0; i < chevrons.length; i++) chevrons[i] = ch.get(i);
        // 첫 회전 자리 흰 화살표: 회전 전 25 m ~ 회전 뒤 20 m
        if (r.turnPt > 0 && r.turnPt < n - 1) {
            float before = (float) (25 / b.mpu * b.scale), after = (float) (20 / b.mpu * b.scale);
            Path a = new Path();
            List<float[]> pts = new ArrayList<float[]>();
            float back = 0;
            int i = r.turnPt;
            pts.add(new float[] {bp[i * 2], bp[i * 2 + 1]});
            while (i > 0 && back < before) {
                float dx = bp[i * 2] - bp[i * 2 - 2], dy = bp[i * 2 + 1] - bp[i * 2 - 1];
                float seg = (float) Math.hypot(dx, dy);
                if (back + seg >= before) {
                    float t = (before - back) / seg;
                    pts.add(0, new float[] {bp[i * 2] - dx * t, bp[i * 2 + 1] - dy * t});
                    back = before;
                } else {
                    pts.add(0, new float[] {bp[i * 2 - 2], bp[i * 2 - 1]});
                    back += seg;
                }
                i--;
            }
            float fwd = 0;
            i = r.turnPt;
            float hx = 0, hy = 0, ex = bp[i * 2], ey = bp[i * 2 + 1];
            while (i < n - 1 && fwd < after) {
                float dx = bp[i * 2 + 2] - bp[i * 2], dy = bp[i * 2 + 3] - bp[i * 2 + 1];
                float seg = (float) Math.hypot(dx, dy);
                if (seg <= 0) { i++; continue; }
                hx = dx / seg;
                hy = dy / seg;
                if (fwd + seg >= after) {
                    float t = (after - fwd) / seg;
                    ex = bp[i * 2] + dx * t;
                    ey = bp[i * 2 + 1] + dy * t;
                    fwd = after;
                } else {
                    ex = bp[i * 2 + 2];
                    ey = bp[i * 2 + 3];
                    fwd += seg;
                }
                pts.add(new float[] {ex, ey});
                i++;
            }
            if (pts.size() >= 2 && (hx != 0 || hy != 0)) {
                a.moveTo(pts.get(0)[0], pts.get(0)[1]);
                for (int k = 1; k < pts.size(); k++) a.lineTo(pts.get(k)[0], pts.get(k)[1]);
                float hs = Math.max(9f, 11f * b.ppm);
                a.moveTo(ex - hx * hs - hy * hs * 0.8f, ey - hy * hs + hx * hs * 0.8f);
                a.lineTo(ex, ey);
                a.lineTo(ex - hx * hs + hy * hs * 0.8f, ey - hy * hs - hx * hs * 0.8f);
                turnArrow = a;
            }
        }
    }

    private void drawLabels(Canvas canvas, Base b, Pal pal, double[] pos, float hd, double scale,
            float carX, float carY, int w, int h) {
        placed.clear();
        float u = unit();
        float cr = 17f * u * 1.4f;
        placed.add(new RectF(carX - cr, carY - cr, carX + cr, carY + cr));
        // 위에 얹히는 속도(왼쪽 위)·회전 안내 카드(오른쪽 위) 자리는 비운다(MapMotionView)
        placed.add(new RectF(0, 0, 150f * u, 110f * u));
        if (turns != null) placed.add(new RectF(w - 360f * u, 0, w, 150f * u));
        double a = Math.toRadians(-hd);
        float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
        float size = 15.5f * u, roadSize = 13.5f * u;
        float hw = Math.max(2.5f, size * 0.2f);
        halo.setStrokeWidth(hw);
        halo.setColor(pal.haloC);
        text.setTextAlign(Paint.Align.CENTER);
        float margin = size * 0.5f;
        int shown = 0;
        // 1) 중요 장소(역·병원·학교·공원·관공서)
        shown += placeLabels(canvas, b, pal, pos, scale, carX, carY, cos, sin, w, h, size, margin, 6, 15, 12);
        // 2) 도로 이름
        shown += placeRoads(canvas, b, pal, pos, scale, carX, carY, cos, sin, w, h, roadSize, 6);
        // 3) 아파트·이름 있는 건물·큰 가게, 4) 작은 가게·동네 이름은 조금만
        shown += placeLabels(canvas, b, pal, pos, scale, carX, carY, cos, sin, w, h, size, margin, 4, 5, 18 - shown);
        placeLabels(canvas, b, pal, pos, scale, carX, carY, cos, sin, w, h, size, margin, 0, 3, Math.min(4, 22 - shown));
    }

    private int placeLabels(Canvas canvas, Base b, Pal pal, double[] pos, double scale, float carX, float carY,
            float cos, float sin, int w, int h, float size, float margin, int minPrio, int maxPrio, int limit) {
        if (b.labels == null || limit <= 0) return 0;
        int n = 0;
        for (Label l : b.labels) {
            if (l.prio < minPrio || l.prio > maxPrio) continue;
            float dx = (float) ((l.x - pos[0]) * scale), dy = (float) ((l.y - pos[1]) * scale);
            float sx = carX + dx * cos - dy * sin, sy = carY + dx * sin + dy * cos;
            float half = l.width * 0.5f + 4;
            if (sx - half < margin || sx + half > w - margin || sy - size < margin || sy + size > h - margin) continue;
            RectF r = new RectF(sx - half - 6, sy - size * 0.75f, sx + half + 6, sy + size * 0.75f);
            if (overlaps(r)) continue;
            placed.add(r);
            boolean bold = l.prio >= 6;
            text.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            halo.setTypeface(text.getTypeface());
            text.setTextSize(size);
            halo.setTextSize(size);
            text.setColor(l.kind == 1 ? pal.hospital : l.kind == 3 ? pal.parkInk : l.kind == 5 ? pal.station : pal.ink);
            float base = sy + size * 0.36f;
            canvas.drawText(l.text, sx, base, halo);
            canvas.drawText(l.text, sx, base, text);
            if (++n >= limit) break;
        }
        return n;
    }

    private int placeRoads(Canvas canvas, Base b, Pal pal, double[] pos, double scale, float carX, float carY,
            float cos, float sin, int w, int h, float size, int limit) {
        if (b.roads == null) return 0;
        HashSet<String> used = new HashSet<String>();
        text.setTypeface(Typeface.DEFAULT);
        halo.setTypeface(Typeface.DEFAULT);
        text.setTextSize(size);
        halo.setTextSize(size);
        text.setColor(pal.roadInk);
        int n = 0;
        for (RoadLabel rl : b.roads) {
            if (used.contains(rl.text)) continue;
            int[] p = rl.pts;
            int m = p.length / 2;
            // 가장 긴 구간
            int best = -1;
            float bestLen = 0, bsx0 = 0, bsy0 = 0, bsx1 = 0, bsy1 = 0;
            for (int i = 0; i + 1 < m; i++) {
                float dx0 = (float) ((p[i * 2] - pos[0]) * scale), dy0 = (float) ((p[i * 2 + 1] - pos[1]) * scale);
                float dx1 = (float) ((p[i * 2 + 2] - pos[0]) * scale), dy1 = (float) ((p[i * 2 + 3] - pos[1]) * scale);
                float sx0 = carX + dx0 * cos - dy0 * sin, sy0 = carY + dx0 * sin + dy0 * cos;
                float sx1 = carX + dx1 * cos - dy1 * sin, sy1 = carY + dx1 * sin + dy1 * cos;
                float len = (float) Math.hypot(sx1 - sx0, sy1 - sy0);
                if (len > bestLen) { bestLen = len; best = i; bsx0 = sx0; bsy0 = sy0; bsx1 = sx1; bsy1 = sy1; }
            }
            if (best < 0 || bestLen < rl.width + size * 2) continue;
            float mx = (bsx0 + bsx1) / 2, my = (bsy0 + bsy1) / 2;
            float edge = size * 1.5f;
            if (mx < edge || mx > w - edge || my < edge || my > h - edge) continue;
            float ang = (float) Math.toDegrees(Math.atan2(bsy1 - bsy0, bsx1 - bsx0));
            if (ang > 90) ang -= 180;
            if (ang < -90) ang += 180;
            double ra = Math.toRadians(ang);
            float ex = (float) (Math.abs(Math.cos(ra)) * rl.width / 2 + Math.abs(Math.sin(ra)) * size / 2);
            float ey = (float) (Math.abs(Math.sin(ra)) * rl.width / 2 + Math.abs(Math.cos(ra)) * size / 2);
            RectF r = new RectF(mx - ex, my - ey, mx + ex, my + ey);
            if (overlaps(r)) continue;
            placed.add(r);
            used.add(rl.text);
            canvas.save();
            canvas.translate(mx, my);
            canvas.rotate(ang);
            canvas.drawText(rl.text, 0, size * 0.36f, halo);
            canvas.drawText(rl.text, 0, size * 0.36f, text);
            canvas.restore();
            if (++n >= limit) break;
        }
        return n;
    }

    private boolean overlaps(RectF r) {
        for (int i = 0; i < placed.size(); i++) if (RectF.intersects(placed.get(i), r)) return true;
        return false;
    }

    // ---------------------------------------------------------------- 경로선

    private void retrace() {
        Base b = base;
        if (turns == null || b == null || b.graph == null || !hasFix) {
            if (route != null) {
                route = null;
                routePath = null;
            }
            return;
        }
        route = Map2dRoute.trace(b.graph, toX, toY, toH, b.mpu, turns);
        routeCx = toX;
        routeCy = toY;
        routePath = null;
        routeBase = null;
    }

    // ---------------------------------------------------------------- 큰 그림(작업 스레드)

    private void requestRender(long now) {
        if (rendering) {
            if (now - renderStartedAt < 8000) return;
            Log.w(TAG, "render stuck > 8s, retrying");
        }
        final Map2dData d = data;
        if (d == null || !hasFix) return;
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float carX = w * 0.5f, carY = h * CAR_Y;
        float reach = (float) Math.hypot(Math.max(carX, w - carX), Math.max(carY, h - carY));
        final int size = Math.min(2048, ((int) Math.ceil(2 * (reach + Math.max(260f, reach * 0.4f))) + 1) & ~1);
        final float ppm = targetPpm;
        final boolean dayNow = day;
        double[] pos = position(now);
        final double mpu = Map2dData.metersPerUnit(Map2dData.latOf(pos[1]));
        final double scale = ppm * mpu;
        // 진행 방향으로 여유를 더 둔다
        double lead = (size / 2.0 - reach - 24) * 0.55 / scale;
        double rad = Math.toRadians(toH);
        final double ax = pos[0] + Math.sin(rad) * lead, ay = pos[1] - Math.cos(rad) * lead;
        final float textSize = 15.5f * unit(), roadSize = 13.5f * unit();
        final Bitmap reuse = spareFree && spare != null && spare.getWidth() == size ? spare : null;
        if (reuse != null) spare = null;
        rendering = true;
        renderStartedAt = now;
        worker.post(new Runnable() {
            @Override public void run() {
                Base nb = null;
                try {
                    nb = render(d, ax, ay, scale, mpu, ppm, dayNow, size, reuse, textSize, roadSize);
                } catch (Throwable t) {
                    Log.w(TAG, "render failed", t);
                }
                final Base done = nb;
                ui.post(new Runnable() {
                    @Override public void run() {
                        rendering = false;
                        if (done == null || data != d) return;
                        Base old = base;
                        base = done;
                        spareFree = false;
                        if (old != null && old.bmp != done.bmp) spare = old.bmp;
                        retrace();
                        if (!readySent) {
                            readySent = true;
                            listener.readyChanged(true);
                        }
                        invalidate();
                    }
                });
            }
        });
    }

    private Map2dData.Tile tile(Map2dData d, int x, int y) {
        long key = ((long) x << 32) ^ (y & 0xFFFFFFFFL);
        Map2dData.Tile t = cache.get(key);
        if (t == null) {
            t = d.load(x, y);
            cache.put(key, t);
        }
        return t;
    }

    private Base render(Map2dData d, double ax, double ay, double scale, double mpu, float ppm, boolean dayMode,
            int size, Bitmap reuse, float textSize, float roadSize) {
        long t0 = SystemClock.uptimeMillis();
        Bitmap bmp = reuse != null ? reuse : Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565);
        Canvas cv = new Canvas(bmp);
        Pal pal = pal(dayMode);
        cv.drawColor(pal.land);
        double half = size / 2.0 / scale;
        int tu = d.tileUnits;
        int x0 = (int) Math.floor((ax - half) / tu), x1 = (int) Math.floor((ax + half) / tu);
        int y0 = (int) Math.floor((ay - half) / tu), y1 = (int) Math.floor((ay + half) / tu);
        List<Map2dData.Tile> tiles = new ArrayList<Map2dData.Tile>();
        int nonEmpty = 0;
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                Map2dData.Tile t = tile(d, x, y);
                tiles.add(t);
                if (t.roadId.length + t.buildingPts.length + t.areaKind.length > 0) nonEmpty++;
            }
        }
        double off = size / 2.0;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        // 1) 면: 숲 → 공원 → 물
        p.setStyle(Paint.Style.FILL);
        for (int kind = Map2dData.AREA_FOREST; kind >= Map2dData.AREA_WATER; kind--) {
            p.setColor(kind == Map2dData.AREA_FOREST ? pal.forest : kind == Map2dData.AREA_PARK ? pal.park : pal.water);
            for (Map2dData.Tile t : tiles) {
                for (int i = 0; i < t.areaKind.length; i++) {
                    if (t.areaKind[i] != kind) continue;
                    Path path = new Path();
                    path.setFillType(Path.FillType.EVEN_ODD);
                    for (int[] ring : t.areaRings[i]) addPoly(path, ring, ax, ay, scale, off, true);
                    cv.drawPath(path, p);
                }
            }
        }
        // 2) 물길·철도
        Path water = new Path(), rail = new Path();
        HashSet<Integer> seen = new HashSet<Integer>();
        for (Map2dData.Tile t : tiles) {
            for (int i = 0; i < t.roadId.length; i++) {
                int c = t.roadClass[i];
                if (c != Map2dData.WATERLINE && c != Map2dData.RAIL) continue;
                if (!seen.add(t.roadId[i])) continue;
                addPoly(c == Map2dData.WATERLINE ? water : rail, t.roadPts[i], ax, ay, scale, off, false);
            }
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(pal.water);
        p.setStrokeWidth(Math.max(2f, Math.min(18f, 8f * ppm)));
        cv.drawPath(water, p);
        // 3) 건물
        Path bld = new Path();
        List<Label> labels = new ArrayList<Label>();
        Paint measure = new Paint(Paint.ANTI_ALIAS_FLAG);
        measure.setTextSize(textSize);
        Paint measureBold = new Paint(measure);
        measureBold.setTypeface(Typeface.DEFAULT_BOLD);
        for (Map2dData.Tile t : tiles) {
            for (int i = 0; i < t.buildingPts.length; i++) {
                int[] pts = t.buildingPts[i];
                addPoly(bld, pts, ax, ay, scale, off, true);
                String name = t.name(t.buildingName[i]);
                if (!name.isEmpty()) {
                    Label l = new Label();
                    long sx = 0, sy = 0;
                    int m = pts.length / 2;
                    for (int k = 0; k < m; k++) { sx += pts[k * 2]; sy += pts[k * 2 + 1]; }
                    l.x = (int) (sx / m);
                    l.y = (int) (sy / m);
                    l.text = name;
                    l.kind = name.contains("아파트") ? 6 : 8;
                    l.prio = name.contains("아파트") ? 5 : 4;
                    l.width = measure.measureText(name);
                    labels.add(l);
                }
            }
            for (int i = 0; i < t.labelKind.length; i++) {
                Label l = new Label();
                l.x = t.labelX[i];
                l.y = t.labelY[i];
                l.kind = t.labelKind[i];
                l.prio = t.labelPrio[i];
                l.text = t.name(t.labelName[i]);
                if (l.text.isEmpty()) continue;
                l.width = (l.prio >= 6 ? measureBold : measure).measureText(l.text);
                labels.add(l);
            }
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(pal.bldg);
        cv.drawPath(bld, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1f);
        p.setColor(pal.bldgEdge);
        cv.drawPath(bld, p);
        // 4) 철도
        p.setStrokeWidth(Math.max(2f, 2.2f * ppm));
        p.setColor(pal.rail);
        cv.drawPath(rail, p);
        // 5) 도로: 등급별 한 줄로 모아 테두리 → 채움. 터널은 흐리게 먼저.
        Path[] roads = new Path[8], tunnels = new Path[8];
        List<RoadLabel> roadLabels = new ArrayList<RoadLabel>();
        Paint roadMeasure = new Paint(Paint.ANTI_ALIAS_FLAG);
        roadMeasure.setTextSize(roadSize);
        seen.clear();
        HashSet<String> roadNames = new HashSet<String>();
        for (Map2dData.Tile t : tiles) {
            for (int i = 0; i < t.roadId.length; i++) {
                int c = t.roadClass[i];
                if (c > 7 || !seen.add(t.roadId[i])) continue;
                boolean tunnel = (t.roadFlags[i] & Map2dData.F_TUNNEL) != 0;
                Path[] set = tunnel ? tunnels : roads;
                if (set[c] == null) set[c] = new Path();
                addPoly(set[c], t.roadPts[i], ax, ay, scale, off, false);
                String name = t.name(t.roadName[i]);
                if (!tunnel && c <= 5 && !name.isEmpty()) {
                    RoadLabel rl = new RoadLabel();
                    rl.pts = t.roadPts[i];
                    rl.text = name;
                    rl.cls = c;
                    rl.width = roadMeasure.measureText(name);
                    roadLabels.add(rl);
                    roadNames.add(name);
                }
            }
        }
        p.setStrokeCap(Paint.Cap.ROUND);
        for (int pass = 0; pass < 2; pass++) {
            Path[] set = pass == 0 ? tunnels : roads;
            p.setAlpha(255);
            for (int c = 7; c >= 0; c--) {
                if (set[c] == null) continue;
                float wpx = Math.max(ROAD_MIN[c], ROAD_M[c] * ppm);
                p.setColor(pal.casing[c]);
                if (pass == 0) p.setAlpha(80);
                p.setStrokeWidth(wpx + Math.max(2f, wpx * 0.18f));
                cv.drawPath(set[c], p);
            }
            for (int c = 7; c >= 0; c--) {
                if (set[c] == null) continue;
                float wpx = Math.max(ROAD_MIN[c], ROAD_M[c] * ppm);
                p.setColor(pal.fill[c]);
                if (pass == 0) p.setAlpha(80);
                p.setStrokeWidth(wpx);
                cv.drawPath(set[c], p);
            }
        }
        Base nb = new Base();
        nb.bmp = bmp;
        nb.ax = ax;
        nb.ay = ay;
        nb.scale = scale;
        nb.mpu = mpu;
        nb.ppm = ppm;
        nb.day = dayMode;
        nb.size = size;
        nb.tiles = nonEmpty;
        Label[] la = labels.toArray(new Label[0]);
        Arrays.sort(la, new Comparator<Label>() {
            @Override public int compare(Label a, Label b) {
                if (a.prio != b.prio) return b.prio - a.prio;
                return a.text.length() - b.text.length();
            }
        });
        nb.labels = la;
        RoadLabel[] ra = roadLabels.toArray(new RoadLabel[0]);
        Arrays.sort(ra, new Comparator<RoadLabel>() {
            @Override public int compare(RoadLabel a, RoadLabel b) { return a.cls - b.cls; }
        });
        nb.roads = ra;
        nb.graph = Map2dRoute.build(tiles);
        Log.i(TAG, "render " + size + "px ppm=" + ppm + " tiles=" + tiles.size() + "/" + nonEmpty + " labels=" + la.length
            + " roads=" + roadNames.size() + " in " + (SystemClock.uptimeMillis() - t0) + "ms");
        return nb;
    }

    private static void addPoly(Path path, int[] pts, double ax, double ay, double scale, double off, boolean close) {
        int n = pts.length / 2;
        if (n < 2) return;
        path.moveTo((float) ((pts[0] - ax) * scale + off), (float) ((pts[1] - ay) * scale + off));
        for (int i = 1; i < n; i++) {
            path.lineTo((float) ((pts[i * 2] - ax) * scale + off), (float) ((pts[i * 2 + 1] - ay) * scale + off));
        }
        if (close) path.close();
    }
}
