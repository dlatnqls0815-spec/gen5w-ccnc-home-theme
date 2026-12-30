package io.github.k8home;

import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Locale;

/**
 * 1.0.50: 차량 상태 위젯 네이티브 Android Canvas 렌더러(783x765 논리 좌표계).
 * split_panel.html 의 renderVehicle()(제미나이 B2 디자인)을 WebView·SVG 없이 1:1 충실히 그린다.
 */
final class VehicleRenderer {
    private static Typeface sans() { return UiFonts.regular(); }
    private static Typeface sansBold() { return UiFonts.medium(); }

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();
    private final Path path = new Path();
    private final DashPathEffect dashWin = new DashPathEffect(new float[] { 4f, 3f }, 0f);
    private final DashPathEffect dashOpen = new DashPathEffect(new float[] { 6f, 5f }, 0f);
    /**
     * 1.0.148: 전조등·브레이크 문구 줄을 없앤 만큼 차 그림(글로·링·차·연결선 끝)을 아래로 내린다.
     * 머리글 아래(~104)와 계기판 도크 위(530) 사이 가운데에 차체가 오도록 하되, 트렁크 열림 점선(차 아래 끝 ~510)이
     * 도크에 가리지 않는 한도(20)로 맞춘다.
     */
    private static final float CAR_DY = 20f;
    /** 1.0.167: 커진 공기압 칸이 양쪽에 같은 너비로 들어가도록 차 그림을 오른쪽으로 옮긴다(왼쪽 목록·오른쪽 다이얼 사이 가운데). */
    private static final float CAR_DX = 14f;
    /** 왼쪽 목록의 오른쪽 끝. 연결선은 여기서 8 떨어져 시작한다. */
    private static final float LEFT_RX = 244f;
    // 공기압 칸: 너비·높이, 차 쪽 끝(왼쪽 칸의 오른쪽·오른쪽 칸의 왼쪽), 앞·뒤 가운데 높이.
    // 앞은 바퀴보다 조금 위(문 연결선·열린 앞문 위), 뒤는 조금 아래(열린 뒷문 아래, 트렁크 연결선 위)로 비켜 놓는다.
    private static final float TIRE_W = 66f, TIRE_H = 58f, TIRE_L = 323f, TIRE_R = 487f, TIRE_FY = 173f, TIRE_RY = 432f;
    // 차 그림 좌표 → 카드 좌표(drawCar 의 translate(254,82)·scale(274/296, 436/472) 와 같아야 한다).
    private static final float CAR_SX = 274f / 296f, CAR_SY = 436f / 472f;

    VehicleRenderer() {
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        text.setStyle(Paint.Style.FILL);
    }

    private static int at(JSONArray a, int i) {
        if (a == null || i < 0 || i >= a.length()) return -1;
        return a.optInt(i, -1);
    }

    private static boolean known(int v) { return v == 0 || v == 1; }

    private static boolean known4(JSONArray a) {
        for (int i = 0; i < 4; i++) if (!known(at(a, i))) return false;
        return true;
    }

    private static String comma(double n) {
        return String.format(Locale.US, "%,d", Math.round(n));
    }

    private static double optNum(JSONObject o, String k, double def) {
        if (o == null || !o.has(k) || o.isNull(k)) return def;
        double v = o.optDouble(k, def);
        return Double.isNaN(v) || Double.isInfinite(v) ? def : v;
    }

    private float baseline(Paint p, float top, float lineH) {
        Paint.FontMetrics fm = p.getFontMetrics();
        return top + (lineH - (fm.descent - fm.ascent)) * 0.5f - fm.ascent;
    }

    private String language;
    private String t(String ko, String en, String es) {
        return "es".equals(language) ? es : "en".equals(language) ? en : ko;
    }

    void draw(Canvas c, JSONObject d, boolean night, String lang, float extra) {
        language = lang;
        if (d == null) d = new JSONObject();
        JSONArray dr = d.optJSONArray("door");
        JSONArray wn = d.optJSONArray("win");
        JSONArray lamp = d.optJSONArray("lamp");
        JSONObject hy = d.optJSONObject("hy");
        if (hy == null) hy = new JSONObject();

        int d0 = at(dr, 0), d1 = at(dr, 1), d2 = at(dr, 2), d3 = at(dr, 3);
        int w0 = at(wn, 0), w1 = at(wn, 1), w2 = at(wn, 2), w3 = at(wn, 3);
        boolean flDoor = d0 == 1, frDoor = d1 == 1, rlDoor = d2 == 1, rrDoor = d3 == 1;
        boolean flWin = w0 == 1, frWin = w1 == 1, rlWin = w2 == 1, rrWin = w3 == 1;
        boolean doorKnown = known4(dr), winKnown = known4(wn);
        int trunkV = d.optInt("trunk", -1), roofV = d.optInt("sunroof", -1), hoodV = d.optInt("hood", -1);
        boolean trunk = trunkV == 1, trunkKnown = known(trunkV);
        boolean roof = roofV == 1, roofKnown = known(roofV);
        boolean hood = hoodV == 1;
        boolean park = d.optInt("park", -1) == 1;

        int head = at(lamp, 2);
        boolean headOn = head == 1 || head == 2;
        boolean tailOn = headOn || at(lamp, 0) == 1 || d.optInt("tail", -1) == 1;
        int brakeV = d.optInt("brake", -1);
        boolean brakeOn = brakeV == 1;

        // 1.0.148: 타이어(앞 왼쪽·앞 오른쪽·뒤 왼쪽·뒤 오른쪽). tire = 공기압 숫자(-1 미수신), tpmsWarn = 순정 저압 경고(0 정상 1 경고 -1 모름).
        JSONArray tireArr = d.optJSONArray("tire");
        JSONArray warnArr = d.optJSONArray("tpmsWarn");
        double[] tire = new double[4];
        int[] tireWarn = new int[4];
        for (int i = 0; i < 4; i++) {
            double v = tireArr == null ? -1 : tireArr.optDouble(i, -1);
            tire[i] = (Double.isNaN(v) || v <= 0 || v > 1000) ? -1 : v;
            tireWarn[i] = at(warnArr, i);
        }
        // 단위는 차 설정(psi·kPa·bar)으로 확인된 글자만. 모르면 단위 줄을 비운다(숫자만).
        String tireUnit = d.optString("tireUnit", "");
        if (!"psi".equals(tireUnit) && !"kPa".equals(tireUnit) && !"bar".equals(tireUnit)) tireUnit = "";

        // 1.0.195(사용자 2026-12-28): 공기압을 한 번도 받은 적 없는 차(베뉴 등)는 칸을 아예 그리지 않고 차 그림도 예전 자리에 둔다.
        // 받은 적 있는 차(tireSeen)는 센서가 자는 동안에도 칸을 그대로 둔다. 저압 경고만 오는 차는 경고 바퀴만 보인다.
        boolean tireAny = d.optBoolean("tireSeen", false);
        for (int i = 0; i < 4; i++) if (tire[i] > 0) tireAny = true;
        boolean tireShown = tireAny;
        for (int i = 0; i < 4; i++) if (tireWarn[i] == 1) tireShown = true;
        float carDx = tireShown ? CAR_DX : 0f;

        int hyReady = hy.optInt("ready", -1), hyMode = hy.optInt("mode", -1);
        boolean evActive = hyReady == 1 && (hyMode == 1 || hyMode == 2 || hyMode == 6);

        double fuelD = optNum(d, "fuel", -1);
        int fuel = (fuelD >= 0 && fuelD <= 100 && Math.floor(fuelD) == fuelD) ? (int) fuelD : -1;
        boolean isEv = hy.optBoolean("isEv", false);
        int evSoc = hy.optInt("socPercent", -1);
        if (isEv && evSoc >= 0 && evSoc <= 100) fuel = evSoc;
        String rangeUnit = "mi".equals(hy.optString("rangeUnit", "")) ? "mi" : "km";
        double evRangeD = isEv ? optNum(hy, "evRange", -1) : -1;
        double rangeD = (evRangeD > 0 && evRangeD < 65535) ? evRangeD : optNum(hy, "totalRange", -1);
        if (rangeD <= 0 || rangeD >= 65535) rangeD = optNum(d, "dte", -1);
        int range = (rangeD > 0 && rangeD < 65535) ? (int) Math.round(rangeD) : -1;

        double econ = -1;
        String econLbl = isEv ? t("평균 전비", "Average", "Media") : t("평균 연비", "Average", "Media");
        String econUnit = isEv ? ("mi".equals(rangeUnit) ? "mi/kWh" : "km/kWh") : ("mi".equals(rangeUnit) ? "mpg" : "km/L");
        double dEcon = optNum(d, "econ", -1);
        double avgFuel = optNum(hy, "avgFuel", -1);
        double tripFuel = optNum(d, "econTrip", -1);
        double eco10s = optNum(d, "econ10s", -1);
        double nowFuel = optNum(d, "econNow", -1);
        if (dEcon > 0 && dEcon < 100) econ = dEcon;
        else if (avgFuel > 0 && avgFuel < 1023) econ = avgFuel / 10.0;
        else if (tripFuel > 0 && tripFuel < 100) econ = tripFuel;
        else if (eco10s > 0 && eco10s < 100) econ = eco10s;
        else if (hy.optInt("ready", 0) != 1 && nowFuel > 0 && nowFuel < 100) { econ = nowFuel; econLbl = t("순간 연비", "Current", "Actual"); }

        double tminD = optNum(d, "tmin", -1);
        String tripTime = (tminD >= 0 && tminD < 6000)
                ? ((int) (tminD / 60) + ":" + String.format(Locale.US, "%02d", ((int) tminD) % 60)) : "";
        double tripD = optNum(d, "trip", -1);
        String tripDist = (tripD >= 0 && tripD < 100000) ? String.format(Locale.US, "%.1f", tripD) : "";
        String tripEff = econ > 0 ? String.format(Locale.US, "%.1f", econ) : "";
        double odoD = optNum(d, "odo", -1);
        String tripTotal = (odoD > 0 && odoD < 10000000) ? comma(odoD) : "";

        boolean allKnown = doorKnown && winKnown && trunkKnown && roofKnown && known(hoodV);
        int doorOpens = (flDoor ? 1 : 0) + (frDoor ? 1 : 0) + (rlDoor ? 1 : 0) + (rrDoor ? 1 : 0);
        int winOpens = (flWin ? 1 : 0) + (frWin ? 1 : 0) + (rlWin ? 1 : 0) + (rrWin ? 1 : 0);
        String firstWin = flWin ? t("운전석", "Driver", "Conductor") : frWin ? t("조수석", "Front R", "Copiloto") : rlWin ? t("뒤(좌)", "Rear L", "Tras. I") : rrWin ? t("뒤(우)", "Rear R", "Tras. D") : "";
        int openCount = doorOpens + winOpens + (trunk ? 1 : 0) + (roof ? 1 : 0) + (hood ? 1 : 0);

        // 1. 상단 헤더
        text.setTypeface(sans());
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(22f);
        text.setColor(night ? 0xff9c9a95 : 0xffd6d4d0);
        c.drawText(t("차량 상태", "Vehicle", "Vehículo"), 36f, baseline(text, 36f, 28f), text);

        text.setTypeface(sansBold());
        text.setTextSize(32f);
        text.setColor(openCount > 0 ? (night ? 0xffff9c73 : 0xffffab88) : (night ? 0xff6de5d1 : 0xff9cf0df));
        String sumTxt = openCount > 0 ? (t("열림 (", "Open (", "Abierto (") + openCount + ")") : allKnown ? t("모두 닫힘", "All closed", "Cerrado") : t("확인 중", "Checking", "Verificando");
        c.drawText(sumTxt, 36f, baseline(text, 66f, 38f), text);

        // 2. 중앙 히어로 글로우 + 링 + K8 차량 (1.0.148: 등화 문구 대신 그림의 빔·후미등만으로 표시, CAR_DY 만큼 아래로)
        // 1.0.148: 좁은 폭(522·540)의 남는 세로 여유를 머리글-본문, 본문-도크에 반씩(예전 .375/.375/.25 는 등화 줄 몫 포함).
        c.translate(0, extra * .5f);
        int heroSave = c.save();
        c.translate(carDx, CAR_DY);
        drawHeroBackdrop(c, night, openCount > 0);
        drawCar(c, night, headOn, head == 2, tailOn, brakeOn,
                flDoor, frDoor, rlDoor, rrDoor, flWin, frWin, rlWin, rrWin, roof, hood, trunk, tireWarn);
        c.restoreToCount(heroSave);
        if (park) {   // 1.0.167: 상향등 빛이 칩을 덮지 않게 차 그림 뒤에 그린다(자리는 머리글 기준 그대로)
            int chipSave = c.save();
            c.translate(0, -extra * .5f);
            drawParkChip(c, night);
            c.restoreToCount(chipSave);
        }
        drawCallouts(c, night, doorOpens > 0, flDoor, winOpens > 0, roof, trunk, carDx);
        if (tireShown) drawTires(c, night, tire, tireWarn, tireUnit, tireAny);

        // 3. 좌측 윙
        drawLeftWing(c, night, d0, d1, d2, d3, flDoor, frDoor, rlDoor, rrDoor, doorOpens, doorKnown,
                w0, w1, w2, w3, winOpens, firstWin, winKnown, roof, roofKnown, trunk, trunkKnown);

        // 4. 우측 윙
        drawRightWing(c, night, evActive, isEv, fuel, range, rangeUnit);

        // 5. 하단 계기판 도크 (1.0.148: 전조등·브레이크 문구 줄 삭제)
        c.translate(0, extra * .5f);
        drawDock(c, night, tripTime, tripDist, tripEff, econLbl, econUnit, rangeUnit, tripTotal);
    }

    private void drawParkChip(Canvas c, boolean night) {
        text.setTypeface(sans());
        text.setTextSize(22f);
        String label = t("주차 브레이크 걸림", "Parking brake on", "Freno de mano");
        float tw = text.measureText(label);
        float w = 12f + 28f + 9f + tw + 18f;
        float right = 783f - 36f;
        float left = right - w;
        rf.set(left, 40f, right, 86f);
        fill.setShader(null);
        fill.setColor(night ? 0xff292829 : 0xff4a494a);
        c.drawRoundRect(rf, 23f, 23f, fill);
        stroke.setShader(null);
        stroke.setPathEffect(null);
        stroke.setStrokeWidth(1.2f);
        stroke.setColor(night ? 0xff424142 : 0x42ffffff);
        c.drawRoundRect(rf, 23f, 23f, stroke);

        // (P) 아이콘
        float ix = left + 12f + 14f, iy = 63f;
        stroke.setColor(0xffff8a5c);
        stroke.setStrokeWidth(2.2f);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        c.drawCircle(ix, iy, 10.5f, stroke);
        rf.set(ix - 12f, iy - 12f, ix + 12f, iy + 12f);
        stroke.setStrokeWidth(2.0f);
        c.drawArc(rf, 145f, 70f, false, stroke);
        c.drawArc(rf, -35f, 70f, false, stroke);
        text.setTypeface(sansBold());
        text.setTextSize(16f);
        text.setTextAlign(Paint.Align.CENTER);
        text.setColor(0xffffab88);
        c.drawText("P", ix, baseline(text, iy - 10f, 20f), text);

        text.setTypeface(sans());
        text.setTextSize(22f);
        text.setTextAlign(Paint.Align.LEFT);
        text.setColor(0xfff4f2ef);
        c.drawText(label, left + 12f + 28f + 9f, baseline(text, 40f, 46f), text);
    }

    private void drawHeroBackdrop(Canvas c, boolean night, boolean warn) {
        int glowCol = warn ? 0x2eff8a5c : (night ? 0x1f2fae9c : 0x1affffff);
        int save = c.save();
        c.translate(247f + 144f, 88f + 208f);
        c.scale(144f, 208f);
        fill.setShader(new RadialGradient(0f, 0f, 1f,
                new int[] { glowCol, 0x00000000 }, new float[] { 0f, 0.70f }, Shader.TileMode.CLAMP));
        c.drawCircle(0f, 0f, 1f, fill);
        fill.setShader(null);
        c.restoreToCount(save);

        stroke.setShader(null);
        stroke.setPathEffect(null);
        stroke.setStrokeWidth(2f);
        stroke.setColor(warn ? 0x47ff8a5c : (night ? 0x14ffffff : 0x1affffff));
        c.drawCircle(263f + 128f, 170f + 128f, 128f, stroke);
    }

    private void drawCar(Canvas c, boolean night, boolean lightsOn, boolean highBeam, boolean tailOn, boolean brakeOn,
            boolean flDoor, boolean frDoor, boolean rlDoor, boolean rrDoor,
            boolean flWin, boolean frWin, boolean rlWin, boolean rrWin,
            boolean roof, boolean hood, boolean trunk, int[] tireWarn) {
        int save = c.save();
        c.translate(254f, 82f);
        c.scale(CAR_SX, CAR_SY);

        int bodyTop = night ? 0xff4f4e4b : 0xff949390;
        int bodyMid = night ? 0xff3d3c3a : 0xff7b7a77;
        int bodyBot = night ? 0xff2e2d2b : 0xff63625f;
        int bodyStroke = night ? 0xffbdbab4 : 0xfff2f0ec;
        int glassTop = night ? 0xff151517 : 0xff2a2a29;
        int glassBot = night ? 0xff252528 : 0xff3d3c3a;
        int seamCol = night ? 0x3dffffff : 0x5cffffff;
        int creaseCol = night ? 0x2effffff : 0x57ffffff;
        int tireFill = night ? 0xff111112 : 0xff242322;
        int tailIdle = trunk ? 0xffff8a5c : (night ? 0xffcf5c52 : 0xffd96c61);

        LinearGradient bodyGrad = new LinearGradient(66f, 0f, 230f, 0f,
                new int[] { bodyBot, bodyMid, bodyTop, bodyMid, bodyBot },
                new float[] { 0f, 0.28f, 0.50f, 0.72f, 1f }, Shader.TileMode.CLAMP);
        LinearGradient glassGrad = new LinearGradient(0f, 112f, 0f, 364f,
                glassTop, glassBot, Shader.TileMode.CLAMP);

        // 전조등 빛 (앞으로 퍼지는 원뿔, 상향등 시 더 선명하게)
        if (lightsOn) {
            int beamTop = highBeam ? 0xd8fff6d8 : 0xb8fff6d8;
            float tipY = highBeam ? -96f : -80f;
            fill.setShader(new LinearGradient(0f, 38f, 0f, tipY, beamTop, 0x00fff6d8, Shader.TileMode.CLAMP));
            path.reset();
            path.moveTo(84f, 38f); path.lineTo(100f, 34f); path.lineTo(132f, tipY); path.lineTo(22f, tipY); path.close();
            c.drawPath(path, fill);
            path.reset();
            path.moveTo(196f, 34f); path.lineTo(212f, 38f); path.lineTo(274f, tipY); path.lineTo(164f, tipY); path.close();
            c.drawPath(path, fill);
            fill.setShader(null);
        }

        // 후미등·브레이크등 붉은 빛
        if (tailOn || brakeOn) {
            int s2 = c.save();
            float cy = brakeOn ? 448f : 440f, rx = brakeOn ? 120f : 96f, ry = brakeOn ? 54f : 36f;
            c.translate(148f, cy);
            c.scale(rx, ry);
            fill.setShader(new RadialGradient(0f, -0.45f, 1.15f,
                    brakeOn ? 0xc0ff2d2d : 0x73ff2d2d, 0x00ff2d2d, Shader.TileMode.CLAMP));
            c.drawCircle(0f, 0f, 1f, fill);
            fill.setShader(null);
            c.restoreToCount(s2);
        }

        // 그림자 + 타이어 4개
        fill.setShader(null);
        fill.setColor(0x57000000);
        rf.set(64f, 24f, 232f, 428f);
        c.drawRoundRect(rf, 58f, 58f, fill);
        // 1.0.148: 순정 저압 경고가 켜진 타이어만 주황색
        for (int i = 0; i < 4; i++) {
            float tx = (i & 1) == 0 ? 62f : 222f, ty = i < 2 ? 66f : 308f;
            fill.setColor(tireWarn[i] == 1 ? 0xffff8a5c : tireFill);
            rf.set(tx, ty, tx + 12f, ty + 58f);
            c.drawRoundRect(rf, 5f, 5f, fill);
        }

        // 차체 외곽
        path.reset();
        path.moveTo(148f, 22f);
        path.cubicTo(178f, 22f, 204f, 28f, 216f, 42f);
        path.cubicTo(228f, 56f, 231f, 86f, 230f, 120f);
        path.cubicTo(229f, 165f, 228f, 240f, 230f, 294f);
        path.cubicTo(232f, 330f, 230f, 364f, 218f, 394f);
        path.cubicTo(208f, 412f, 182f, 422f, 148f, 422f);
        path.cubicTo(114f, 422f, 88f, 412f, 78f, 394f);
        path.cubicTo(66f, 364f, 64f, 330f, 66f, 294f);
        path.cubicTo(68f, 240f, 67f, 165f, 66f, 120f);
        path.cubicTo(65f, 86f, 68f, 56f, 80f, 42f);
        path.cubicTo(92f, 28f, 118f, 22f, 148f, 22f);
        path.close();
        fill.setShader(bodyGrad);
        c.drawPath(path, fill);
        fill.setShader(null);
        stroke.setPathEffect(null);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setColor(bodyStroke);
        stroke.setStrokeWidth(2.4f);
        c.drawPath(path, stroke);

        // 보닛 라인
        stroke.setColor(seamCol); stroke.setStrokeWidth(1.6f);
        path.reset(); path.moveTo(114f, 28f); path.quadTo(148f, 24f, 182f, 28f); c.drawPath(path, stroke);
        stroke.setColor(creaseCol); stroke.setStrokeWidth(1.8f);
        path.reset(); path.moveTo(96f, 48f); path.quadTo(102f, 90f, 92f, 132f);
        path.moveTo(200f, 48f); path.quadTo(194f, 90f, 204f, 132f); c.drawPath(path, stroke);
        stroke.setStrokeWidth(1.5f);
        path.reset(); path.moveTo(122f, 36f); path.quadTo(118f, 84f, 110f, 124f);
        path.moveTo(174f, 36f); path.quadTo(178f, 84f, 186f, 124f); c.drawPath(path, stroke);

        // 헤드램프
        path.reset();
        path.moveTo(78f, 46f); path.quadTo(86f, 34f, 106f, 30f);
        path.moveTo(218f, 46f); path.quadTo(210f, 34f, 190f, 30f);
        if (lightsOn) {
            stroke.setColor(0x47fff6d8); stroke.setStrokeWidth(14f); c.drawPath(path, stroke);
            stroke.setColor(0x8cfff6d8); stroke.setStrokeWidth(8f); c.drawPath(path, stroke);
        }
        stroke.setColor(lightsOn ? 0xe6ffffff : 0xe6eff7ff);
        stroke.setStrokeWidth(lightsOn ? 5f : 2.6f);
        c.drawPath(path, stroke);

        // 사이드 미러
        fill.setShader(bodyGrad);
        stroke.setColor(bodyStroke); stroke.setStrokeWidth(2f);
        path.reset();
        path.moveTo(67f, 136f); path.lineTo(51f, 146f); path.cubicTo(48f, 148f, 48f, 156f, 53f, 158f); path.lineTo(67f, 154f); path.close();
        c.drawPath(path, fill); c.drawPath(path, stroke);
        path.reset();
        path.moveTo(229f, 136f); path.lineTo(245f, 146f); path.cubicTo(248f, 148f, 248f, 156f, 243f, 158f); path.lineTo(229f, 154f); path.close();
        c.drawPath(path, fill); c.drawPath(path, stroke);
        fill.setShader(null);
        stroke.setColor(0xa6ffffff); stroke.setStrokeWidth(1.4f);
        c.drawLine(51f, 149f, 58f, 145f, stroke);
        c.drawLine(245f, 149f, 238f, 145f, stroke);

        // 앞유리 + 광택
        fill.setShader(glassGrad);
        path.reset();
        path.moveTo(86f, 132f); path.quadTo(148f, 112f, 210f, 132f); path.lineTo(198f, 180f); path.quadTo(148f, 170f, 98f, 180f); path.close();
        c.drawPath(path, fill);
        fill.setShader(new LinearGradient(92f, 120f, 202f, 172f, 0x3dffffff, 0x00ffffff, Shader.TileMode.CLAMP));
        path.reset();
        path.moveTo(92f, 136f); path.quadTo(148f, 120f, 202f, 136f); path.lineTo(172f, 172f); path.quadTo(148f, 168f, 112f, 172f); path.close();
        c.drawPath(path, fill);

        // 루프 + 선루프 + 뒷유리
        fill.setShader(null); fill.setColor(bodyMid);
        stroke.setColor(seamCol); stroke.setStrokeWidth(1.4f);
        path.reset();
        path.moveTo(98f, 180f); path.quadTo(148f, 170f, 198f, 180f); path.lineTo(196f, 294f); path.quadTo(148f, 302f, 100f, 294f); path.close();
        c.drawPath(path, fill); c.drawPath(path, stroke);

        fill.setShader(glassGrad);
        stroke.setStrokeWidth(1.6f);
        rf.set(105f, 190f, 191f, 282f);
        c.drawRoundRect(rf, 12f, 12f, fill);
        c.drawRoundRect(rf, 12f, 12f, stroke);
        stroke.setColor(0x29ffffff); stroke.setStrokeWidth(4f);
        c.drawLine(106f, 236f, 190f, 236f, stroke);

        path.reset();
        path.moveTo(100f, 294f); path.quadTo(148f, 302f, 196f, 294f); path.lineTo(208f, 346f); path.quadTo(148f, 364f, 88f, 346f); path.close();
        c.drawPath(path, fill);

        // 측면 창문 4개
        drawSideWin(c, glassGrad, 0, flWin);
        drawSideWin(c, glassGrad, 1, frWin);
        drawSideWin(c, glassGrad, 2, rlWin);
        drawSideWin(c, glassGrad, 3, rrWin);
        fill.setShader(null);

        // 문 이음선 + 손잡이 + 주유구 + 트렁크선
        stroke.setColor(seamCol); stroke.setStrokeWidth(1.6f);
        c.drawLine(67f, 148f, 84f, 152f, stroke);
        c.drawLine(67f, 236f, 96f, 236f, stroke);
        c.drawLine(67f, 326f, 84f, 320f, stroke);
        c.drawLine(229f, 148f, 212f, 152f, stroke);
        c.drawLine(229f, 236f, 200f, 236f, stroke);
        c.drawLine(229f, 326f, 212f, 320f, stroke);

        fill.setColor((bodyStroke & 0x00ffffff) | 0xa6000000);
        rf.set(70f, 210f, 73.5f, 224f); c.drawRoundRect(rf, 1.7f, 1.7f, fill);
        rf.set(70f, 294f, 73.5f, 308f); c.drawRoundRect(rf, 1.7f, 1.7f, fill);
        rf.set(222.5f, 210f, 226f, 224f); c.drawRoundRect(rf, 1.7f, 1.7f, fill);
        rf.set(222.5f, 294f, 226f, 308f); c.drawRoundRect(rf, 1.7f, 1.7f, fill);

        stroke.setStrokeWidth(1.3f);
        rf.set(72f, 344f, 79f, 355f); c.drawRoundRect(rf, 2.5f, 2.5f, stroke);

        stroke.setStrokeWidth(1.6f);
        path.reset(); path.moveTo(84f, 352f); path.quadTo(148f, 368f, 212f, 352f); c.drawPath(path, stroke);
        c.drawLine(84f, 352f, 78f, 394f, stroke);
        c.drawLine(212f, 352f, 218f, 394f, stroke);

        // 후미등 + 브레이크등 + 보조제동등(HMSL)
        path.reset(); path.moveTo(82f, 402f); path.quadTo(148f, 416f, 214f, 402f);
        if (tailOn || brakeOn) {
            stroke.setColor(0x4dff3b30); stroke.setStrokeWidth(brakeOn ? 18f : 12f); c.drawPath(path, stroke);
            stroke.setColor(0x99ff3b30); stroke.setStrokeWidth(brakeOn ? 11f : 7f); c.drawPath(path, stroke);
        }
        stroke.setColor(brakeOn ? 0xffff5a4e : tailOn ? 0xffff3b30 : tailIdle);
        stroke.setStrokeWidth(brakeOn ? 6f : tailOn ? 4.6f : 3.6f);
        c.drawPath(path, stroke);

        if (brakeOn) {
            stroke.setColor(0x59ff3b30); stroke.setStrokeWidth(12f); c.drawLine(132f, 298f, 164f, 298f, stroke);
            stroke.setColor(0xffff6a5e); stroke.setStrokeWidth(3.5f); c.drawLine(132f, 298f, 164f, 298f, stroke);
        }

        // 열린 문 4개
        if (flDoor) drawOpenDoor(c, true, 148f);
        if (frDoor) drawOpenDoor(c, false, 148f);
        if (rlDoor) drawOpenDoor(c, true, 236f);
        if (rrDoor) drawOpenDoor(c, false, 236f);

        // 선루프 열림
        if (roof) {
            fill.setColor(0x61ff8a5c); stroke.setColor(0xffff8a5c); stroke.setStrokeWidth(3f);
            rf.set(105f, 190f, 191f, 282f); c.drawRoundRect(rf, 12f, 12f, fill); c.drawRoundRect(rf, 12f, 12f, stroke);
            fill.setColor(0x73ff8a5c); stroke.setColor(0xffffd8c7); stroke.setStrokeWidth(1.6f);
            rf.set(110f, 196f, 186f, 240f); c.drawRoundRect(rf, 7f, 7f, fill); c.drawRoundRect(rf, 7f, 7f, stroke);
        }

        // 후드 열림
        if (hood) {
            path.reset();
            path.moveTo(80f, 42f); path.cubicTo(92f, 28f, 118f, 22f, 148f, 22f);
            path.cubicTo(178f, 22f, 204f, 28f, 216f, 42f); path.cubicTo(226f, 58f, 229f, 92f, 228f, 126f);
            path.quadTo(148f, 110f, 68f, 126f); path.cubicTo(67f, 92f, 70f, 58f, 80f, 42f); path.close();
            fill.setColor(0x66ff8a5c); c.drawPath(path, fill);
            stroke.setColor(0xffff8a5c); stroke.setStrokeWidth(3f); c.drawPath(path, stroke);
            stroke.setColor(0xffffab88); stroke.setStrokeWidth(2.4f); stroke.setPathEffect(dashOpen);
            path.reset(); path.moveTo(92f, 14f); path.quadTo(148f, 2f, 204f, 14f); c.drawPath(path, stroke);
            stroke.setPathEffect(null);
        }

        // 트렁크 열림
        if (trunk) {
            path.reset();
            path.moveTo(84f, 352f); path.quadTo(148f, 368f, 212f, 352f); path.lineTo(204f, 414f); path.quadTo(148f, 424f, 92f, 414f); path.close();
            fill.setColor(0x57ff8a5c); c.drawPath(path, fill);
            stroke.setColor(0xffff8a5c); stroke.setStrokeWidth(2.2f); c.drawPath(path, stroke);
            path.reset();
            path.moveTo(82f, 378f); path.quadTo(148f, 394f, 214f, 378f); path.lineTo(220f, 442f); path.quadTo(148f, 462f, 76f, 442f); path.close();
            fill.setColor(0x85ff8a5c); c.drawPath(path, fill);
            stroke.setColor(0xffff8a5c); stroke.setStrokeWidth(3.2f); c.drawPath(path, stroke);
            stroke.setColor(0xffffab88); stroke.setStrokeWidth(2.4f); stroke.setPathEffect(dashOpen);
            path.reset(); path.moveTo(88f, 456f); path.quadTo(148f, 470f, 208f, 456f); c.drawPath(path, stroke);
            stroke.setPathEffect(null);
        }

        c.restoreToCount(save);
    }

    private void drawSideWin(Canvas c, LinearGradient glassGrad, int which, boolean open) {
        path.reset();
        if (which == 0) { path.moveTo(75f, 152f); path.lineTo(93f, 182f); path.lineTo(93f, 233f); path.lineTo(74f, 233f); }
        else if (which == 1) { path.moveTo(221f, 152f); path.lineTo(203f, 182f); path.lineTo(203f, 233f); path.lineTo(222f, 233f); }
        else if (which == 2) { path.moveTo(74f, 240f); path.lineTo(93f, 240f); path.lineTo(94f, 294f); path.lineTo(82f, 326f); path.quadTo(75f, 292f, 74f, 240f); }
        else { path.moveTo(222f, 240f); path.lineTo(203f, 240f); path.lineTo(202f, 294f); path.lineTo(214f, 326f); path.quadTo(221f, 292f, 222f, 240f); }
        path.close();
        fill.setShader(glassGrad);
        c.drawPath(path, fill);
        if (open) {
            fill.setShader(null);
            fill.setColor(0x80ff8a5c);
            c.drawPath(path, fill);
            stroke.setColor(0xffff8a5c); stroke.setStrokeWidth(3f);
            c.drawPath(path, stroke);
            stroke.setColor(0xffffd8c7); stroke.setStrokeWidth(2.2f);
            if (which == 0) c.drawLine(74f, 194f, 93f, 194f, stroke);
            else if (which == 1) c.drawLine(203f, 194f, 222f, 194f, stroke);
            else if (which == 2) c.drawLine(76f, 278f, 93f, 278f, stroke);
            else c.drawLine(203f, 278f, 220f, 278f, stroke);
        }
    }

    private void drawOpenDoor(Canvas c, boolean left, float y0) {
        if (left) {
            fill.setShader(new LinearGradient(67f, y0, 17f, y0 + 86f, 0x8cff8a5c, 0x1aff8a5c, Shader.TileMode.CLAMP));
            path.reset(); path.moveTo(67f, y0); path.lineTo(17f, y0 + 65f); path.quadTo(38f, y0 + 84f, 67f, y0 + 86f); path.close();
            c.drawPath(path, fill);
            fill.setShader(null);
            stroke.setColor(0xffff8a5c); stroke.setStrokeWidth(4.5f); c.drawLine(67f, y0 + 2f, 67f, y0 + 86f, stroke);
            path.reset(); path.moveTo(67f, y0); path.lineTo(16f, y0 + 64f); path.lineTo(22f, y0 + 70f); path.lineTo(70f, y0 + 14f); path.close();
            fill.setColor(0xffff8a5c); c.drawPath(path, fill);
            stroke.setColor(0xffffd8c7); stroke.setStrokeWidth(1.5f); c.drawPath(path, stroke);
        } else {
            fill.setShader(new LinearGradient(229f, y0, 279f, y0 + 86f, 0x8cff8a5c, 0x1aff8a5c, Shader.TileMode.CLAMP));
            path.reset(); path.moveTo(229f, y0); path.lineTo(279f, y0 + 65f); path.quadTo(258f, y0 + 84f, 229f, y0 + 86f); path.close();
            c.drawPath(path, fill);
            fill.setShader(null);
            stroke.setColor(0xffff8a5c); stroke.setStrokeWidth(4.5f); c.drawLine(229f, y0 + 2f, 229f, y0 + 86f, stroke);
            path.reset(); path.moveTo(229f, y0); path.lineTo(280f, y0 + 64f); path.lineTo(274f, y0 + 70f); path.lineTo(226f, y0 + 14f); path.close();
            fill.setColor(0xffff8a5c); c.drawPath(path, fill);
            stroke.setColor(0xffffd8c7); stroke.setStrokeWidth(1.5f); c.drawPath(path, stroke);
        }
    }

    private void drawCallouts(Canvas c, boolean night, boolean doorOpen, boolean flDoor,
            boolean winOpen, boolean roofOpen, boolean trunkOpen, float dx) {
        int save = c.save();
        c.translate(254f, 124f);
        // 차 쪽 끝은 차 그림(dx·CAR_DY)을 따라간다. 문·트렁크 선은 공기압 칸을 피해 칸 아래로 지나간다.
        float x0 = LEFT_RX + 8f - 254f, x1 = x0 + 18f, dy = CAR_DY;
        drawCalloutLine(c, night, x0, 97f, x1, 97f, (flDoor ? 40f : 62f) + dx, (flDoor ? 122f : 132f) + dy, doorOpen);
        drawCalloutLine(c, night, x0, 192f, x1, 192f, 78f + dx, 154f + dy, winOpen);
        drawCalloutLine(c, night, x0, 260f, x1, 260f, 97f + dx, 212f + dy, roofOpen);
        drawCalloutLine(c, night, x0, 344f, x1, 344f, 80f + dx, (trunkOpen ? 332f : 324f) + dy, trunkOpen);
        c.restoreToCount(save);
    }

    private void drawCalloutLine(Canvas c, boolean night, float x0, float y0, float x1, float y1,
            float tx, float ty, boolean hot) {
        int col = hot ? 0xf2ff8a5c : (night ? 0x38ffffff : 0x52ffffff);
        stroke.setPathEffect(null);
        stroke.setColor(col);
        stroke.setStrokeWidth(hot ? 2.2f : 1.4f);
        path.reset(); path.moveTo(x0, y0); path.lineTo(x1, y1); path.lineTo(tx, ty);
        c.drawPath(path, stroke);
        fill.setShader(null);
        if (hot) {
            fill.setColor(0x47ff8a5c); c.drawCircle(tx, ty, 7f, fill);
            stroke.setColor(0xffff8a5c); stroke.setStrokeWidth(1.6f); c.drawCircle(tx, ty, 7f, stroke);
            fill.setColor(0xffffd8c7); c.drawCircle(tx, ty, 3f, fill);
        } else {
            fill.setColor(col); c.drawCircle(tx, ty, 3f, fill);
        }
    }

    private void drawLeftWing(Canvas c, boolean night,
            int d0, int d1, int d2, int d3, boolean flDoor, boolean frDoor, boolean rlDoor, boolean rrDoor,
            int doorOpens, boolean doorKnown,
            int w0, int w1, int w2, int w3, int winOpens, String firstWin, boolean winKnown,
            boolean roof, boolean roofKnown, boolean trunk, boolean trunkKnown) {
        float lx = 36f, rx = LEFT_RX;
        int divCol = night ? 0x1affffff : 0x24ffffff;
        int okCol = night ? 0xff6de5d1 : 0xff9cf0df;
        int warnCol = night ? 0xffff9c73 : 0xffffab88;

        // 1) 문 섹션 (y=124..260)
        drawWingHead(c, lx, rx, 128f, t("문", "Doors", "Puertas"), null, night,
                doorOpens > 0 ? (doorOpens + t("곳 열림", " open", " ab.")) : doorKnown ? t("닫힘", "Closed", "Cerrado") : "–", doorOpens > 0, okCol, warnCol);
        drawDoorRow(c, lx, rx, 166f, t("운전석", "Driver", "Conductor"), d0, null, night);
        drawDoorRow(c, lx, rx, 194f, t("조수석", "Front R", "Copiloto"), d1, null, night);
        int rearSt = (rlDoor || rrDoor) ? 1 : (d2 == 0 && d3 == 0) ? 0 : -1;
        String rearSub = (rlDoor && rrDoor) ? t("열림", "Open", "Abierto") : rlDoor ? t("좌 열림", "Left", "Izq.") : t("우 열림", "Right", "Der.");
        drawDoorRow(c, lx, rx, 222f, t("뒷좌석", "Rear", "Atrás"), rearSt, rearSub, night);
        drawHLine(c, lx, rx, 260f, divCol);

        // 2) 창문 섹션 (y=260..352)
        String winStat = winOpens > 1 ? (winOpens + t("곳 열림", " open", " ab.")) : winOpens == 1 ? (firstWin + t(" 열림", "", "")) : winKnown ? t("닫힘", "Closed", "Cerrado") : "–";
        drawWingHead(c, lx, rx, 268f, t("창문", "Windows", "Ventanas"), t("4개", "", ""), night, winStat, winOpens > 0, okCol, warnCol);
        int[] ws = { w0, w1, w2, w3 };
        for (int i = 0; i < 4; i++) {
            float bx = lx + i * 54f;
            rf.set(bx, 310f, bx + 46f, 322f);
            fill.setShader(null);
            stroke.setPathEffect(null);
            if (ws[i] == 1) {
                fill.setColor(0xffff8a5c); c.drawRoundRect(rf, 6f, 6f, fill);
                stroke.setColor(0xffffd8c7); stroke.setStrokeWidth(1.2f); c.drawRoundRect(rf, 6f, 6f, stroke);
            } else if (ws[i] == 0) {
                fill.setColor(0x572fae9c); c.drawRoundRect(rf, 6f, 6f, fill);
                stroke.setColor(0x737fe0cf); stroke.setStrokeWidth(1.2f); c.drawRoundRect(rf, 6f, 6f, stroke);
            } else {
                stroke.setColor(0xffaaaaaa); stroke.setStrokeWidth(1.2f); stroke.setPathEffect(dashWin);
                c.drawRoundRect(rf, 6f, 6f, stroke);
                stroke.setPathEffect(null);
            }
        }
        drawHLine(c, lx, rx, 352f, divCol);

        // 3) 선루프 섹션 (y=352..416)
        drawWingHead(c, lx, rx, 368f, t("선루프", "Sunroof", "Techo"), null, night,
                roof ? t("열림", "Open", "Abierto") : roofKnown ? t("닫힘", "Closed", "Cerrado") : "–", roof, okCol, warnCol);
        drawHLine(c, lx, rx, 416f, divCol);

        // 4) 트렁크 섹션 (y=416..480)
        drawWingHead(c, lx, rx, 432f, t("트렁크", "Trunk", "Maletero"), null, night,
                trunk ? t("열림", "Open", "Abierto") : trunkKnown ? t("닫힘", "Closed", "Cerrado") : "–", trunk, okCol, warnCol);
    }

    private void drawWingHead(Canvas c, float lx, float rx, float y, String title, String tag,
            boolean night, String stat, boolean warn, int okCol, int warnCol) {
        text.setTypeface(sansBold());
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(24f);
        float space = rx - lx - text.measureText(title) - 10f;
        if (tag != null && !tag.isEmpty()) space -= text.measureText(tag) + 6f;
        text.setColor(0xffffffff);
        c.drawText(title, lx, baseline(text, y, 30f), text);
        if (tag != null) {
            float tw = text.measureText(title);
            text.setTypeface(sans());
            text.setTextSize(21f);
            text.setColor(night ? 0xff9c9a95 : 0xffcbc9c4);
            c.drawText(tag, lx + tw + 6f, baseline(text, y, 30f), text);
        }
        text.setTypeface(warn ? sansBold() : sans());
        text.setTextAlign(Paint.Align.RIGHT);
        text.setTextSize(22f);
        text.setColor(warn ? warnCol : okCol);
        float actual = text.measureText(stat);
        if (actual > space) text.setTextSize(22f * space / actual);
        c.drawText(stat, rx, baseline(text, y, 30f), text);
    }

    private void drawDoorRow(Canvas c, float lx, float rx, float y, String label, int state, String sub, boolean night) {
        boolean open = state == 1;
        String val = open ? (sub != null ? sub : t("열림", "Open", "Abierto")) : state == 0 ? t("닫힘", "Closed", "Cerrado") : "–";
        text.setTypeface(open ? sansBold() : sans());
        text.setTextSize(21f);
        text.setTextAlign(Paint.Align.LEFT);
        text.setColor(open ? 0xffffffff : (night ? 0xffa9a7a4 : 0xffd6d4d0));
        c.drawText(label, lx + 2f, baseline(text, y, 26f), text);
        text.setTextAlign(Paint.Align.RIGHT);
        text.setColor(open ? 0xffff9c73 : (night ? 0xff8c8a86 : 0xffcbc9c4));
        c.drawText(val, rx, baseline(text, y, 26f), text);
    }

    private void drawRightWing(Canvas c, boolean night, boolean evActive, boolean isEv, int fuel, int range, String rangeUnit) {
        float cx = 528f + 219f * 0.5f;

        if (evActive) {
            rf.set(cx - 26f, 90f, cx + 26f, 118f);
            fill.setShader(null);
            fill.setColor(night ? 0xff22554c : 0xff87efd2);
            c.drawRoundRect(rf, 14f, 14f, fill);
            text.setTypeface(sansBold());
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(20f);
            text.setColor(night ? 0xff94f8df : 0xff12382f);
            c.drawText("EV", cx, baseline(text, 90f, 28f), text);
        }

        text.setTypeface(sans());
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(22f);
        text.setColor(night ? 0xff9c9a95 : 0xffd6d4d0);
        c.drawText(isEv ? t("배터리 잔량", "Battery", "Batería") : t("연료 잔량", "Fuel level", "Nivel"), cx, baseline(text, 124f, 28f), text);

        // 연료 원형 다이얼 (left=539, top=158, 196x184, center 98,96, r=74)
        float dcx = 539f + 98f, dcy = 158f + 96f, r = 74f;
        stroke.setPathEffect(null);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeWidth(2f);
        stroke.setColor(night ? 0x47ffffff : 0x5cffffff);
        for (int i = 0; i <= 4; i++) {
            double rad = Math.toRadians(150.0 + i * 60.0);
            float cos = (float) Math.cos(rad), sin = (float) Math.sin(rad);
            c.drawLine(dcx + 85f * cos, dcy + 85f * sin, dcx + 92f * cos, dcy + 92f * sin, stroke);
        }
        rf.set(dcx - r, dcy - r, dcx + r, dcy + r);
        stroke.setStrokeWidth(14f);
        stroke.setShader(null);
        stroke.setColor(night ? 0xff313031 : 0x47000000);
        c.drawArc(rf, 150f, 240f, false, stroke);

        int pct = fuel < 0 ? 0 : fuel;
        if (pct > 0) {
            float sweep = (pct / 100f) * 240f;
            stroke.setShader(new LinearGradient(dcx - r, dcy + r, dcx + r, dcy - r,
                    0xff2fae9c, 0xff6ae9d2, Shader.TileMode.CLAMP));
            c.drawArc(rf, 150f, sweep, false, stroke);
            stroke.setShader(null);
            double rad = Math.toRadians(150.0 + sweep);
            fill.setShader(null);
            fill.setColor(0xffffffff);
            c.drawCircle(dcx + r * (float) Math.cos(rad), dcy + r * (float) Math.sin(rad), 4.5f, fill);
        }

        // 다이얼 숫자 + %
        if (fuel < 0) {
            text.setTypeface(sansBold());
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(46f);
            text.setColor(0xffffffff);
            c.drawText("–", cx, baseline(text, 222f, 52f), text);
        } else {
            drawNumUnitCenter(c, cx, 222f, 52f, String.valueOf(fuel), "%", 46f, 23f,
                    0xffffffff, night ? 0xffa9a7a4 : 0xffd6d4d0, 2f);
        }

        text.setTypeface(sans());
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(21f);
        text.setColor(night ? 0xff9c9a95 : 0xffcbc9c4);
        c.drawText(isEv ? t("배터리", "Battery", "Batería") : t("연료", "Fuel", "Combust."), cx, baseline(text, 290f, 26f), text);

        // 구분선
        drawHLine(c, 554f, 721f, 362f, night ? 0x1cffffff : 0x29ffffff);

        // 주행 가능 거리
        text.setTypeface(sans());
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(21f);
        text.setColor(night ? 0xff9c9a95 : 0xffd6d4d0);
        c.drawText(t("주행 가능 거리", "Range", "Autonomía"), cx, baseline(text, 380f, 28f), text);

        int rngCol = night ? 0xff6de5d1 : 0xff9cf0df;
        if (range < 0) {
            text.setTypeface(sansBold());
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(46f);
            text.setColor(rngCol);
            c.drawText("–", cx, baseline(text, 416f, 52f), text);
        } else {
            drawNumUnitCenter(c, cx, 416f, 52f, String.valueOf(range), rangeUnit, 46f, 23f,
                    rngCol, night ? 0xffa9a7a4 : 0xffd6d4d0, 4f);
        }
    }

    /**
     * 1.0.148: 바퀴 옆 공기압 칸 4개(앞 왼쪽·앞 오른쪽·뒤 왼쪽·뒤 오른쪽). 숫자는 차에서 실제로 받은 값만 쓰고,
     * 못 받은 바퀴는 '–'. 순정 저압 경고만 오는 차(all=false)는 경고 바퀴에만 '저압'.
     * 1.0.167: 주행 중에도 읽히게 칸·글자를 키우고, 저압은 칸 전체를 주황으로 채운다. 네 칸의 크기와 숫자 크기는 늘 같다.
     */
    private void drawTires(Canvas c, boolean night, double[] tire, int[] warn, String unit, boolean all) {
        int bg = night ? 0xff212021 : 0xff4a494a;
        int edge = night ? 0xff424142 : 0xff6a696a;
        int dim = night ? 0xff8c8a86 : 0xffcbc9c4;
        int unitCol = night ? 0xffc4c2be : 0xffe2e0dc;
        int hotInk = 0xff2a1208;
        boolean hasUnit = !unit.isEmpty();
        float inner = TIRE_W - 8f;

        String[] num = new String[4];
        float numSize = 36f;
        text.setTypeface(sansBold());
        text.setTextSize(36f);
        for (int i = 0; i < 4; i++) {
            if (tire[i] <= 0) continue;
            num[i] = "bar".equals(unit) ? String.format(Locale.US, "%.1f", tire[i]) : String.valueOf(Math.round(tire[i]));
            numSize = Math.min(numSize, 36f * inner / text.measureText(num[i]));
        }

        text.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < 4; i++) {
            float l = (i & 1) == 0 ? TIRE_L - TIRE_W : TIRE_R;
            float cy = i < 2 ? TIRE_FY : TIRE_RY, top = cy - TIRE_H * 0.5f;
            boolean hot = warn[i] == 1;
            if (!all && !hot) continue;
            rf.set(l, top, l + TIRE_W, top + TIRE_H);
            fill.setShader(null);
            fill.setColor(hot ? 0xffff8a5c : bg);
            c.drawRoundRect(rf, 14f, 14f, fill);
            stroke.setShader(null);
            stroke.setPathEffect(null);
            stroke.setStrokeWidth(hot ? 2f : 1.2f);
            stroke.setColor(hot ? 0xffffd8c7 : edge);
            c.drawRoundRect(rf, 14f, 14f, stroke);

            float mid = l + TIRE_W * 0.5f;
            if (num[i] != null) {
                text.setTypeface(sansBold());
                text.setTextSize(numSize);
                text.setColor(hot ? hotInk : 0xffffffff);
                // 숫자 높이(대문자 높이)는 글자 크기의 약 0.71
                c.drawText(num[i], mid, hasUnit ? top + 33f : cy + numSize * 0.355f, text);
                if (hasUnit) {
                    text.setTypeface(hot ? sansBold() : sans());
                    text.setTextSize(17f);
                    text.setColor(hot ? hotInk : unitCol);
                    c.drawText(unit, mid, top + 52f, text);
                }
            } else {
                String label = hot ? t("저압", "LOW", "BAJA") : "–";
                text.setTypeface(hot ? sansBold() : sans());
                text.setTextSize(30f);
                float tw = text.measureText(label);
                if (tw > inner) text.setTextSize(30f * inner / tw);
                text.setColor(hot ? hotInk : dim);
                c.drawText(label, mid, baseline(text, top, TIRE_H), text);
            }
        }
    }

    private void drawDock(Canvas c, boolean night, String time, String dist, String eff, String effLbl, String effUnit, String distUnit, String total) {
        rf.set(36f, 530f, 747f, 729f);
        fill.setShader(null);
        fill.setColor(night ? 0xff212021 : 0xff4a4a4a);
        c.drawRoundRect(rf, 20f, 20f, fill);
        fill.setShader(null);
        stroke.setPathEffect(null);
        stroke.setStrokeWidth(1.2f);
        stroke.setColor(night ? 0xff292829 : 0x24ffffff);
        c.drawRoundRect(rf, 20f, 20f, stroke);

        // 도크 헤더
        fill.setColor(0xff2fae9c);
        c.drawCircle(36f + 29f, 530f + 27f, 5f, fill);
        text.setTypeface(sansBold());
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(23f);
        text.setColor(0xffffffff);
        c.drawText(t("이번 주행", "This trip", "Viaje"), 36f + 44f, baseline(text, 542f, 30f), text);

        text.setTypeface(sans());
        text.setTextAlign(Paint.Align.RIGHT);
        text.setTextSize(21f);
        text.setColor(night ? 0xff9c9a95 : 0xffcbc9c4);
        c.drawText(t("주행 계기", "Trip data", "Datos"), 747f - 24f, baseline(text, 543f, 28f), text);

        int divCol = night ? 0x14ffffff : 0x1fffffff;
        drawHLine(c, 36f, 747f, 584f, divCol);

        float[] colX = { 36f, 192f, 367f, 549f };
        float[] colW = { 156f, 175f, 182f, 198f };
        String[] lbls = { t("주행 시간", "Duration", "Duración"), t("주행 거리", "Distance", "Distancia"), effLbl, t("총 주행", "Odometer", "Total") };
        String[] vals = { time, dist, eff, total };
        String[] units = { "", distUnit, effUnit, distUnit };
        int unitCol = night ? 0xff5fd2be : 0xff8be6d5;

        for (int i = 0; i < 4; i++) {
            if (i > 0) {
                stroke.setColor(divCol); stroke.setStrokeWidth(1f);
                c.drawLine(colX[i], 598f, colX[i], 714f, stroke);
            }
            float ccx = colX[i] + colW[i] * 0.5f;
            text.setTypeface(sans());
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(22f);
            text.setColor(night ? 0xff9c9a95 : 0xffcbc9c4);
            c.drawText(lbls[i], ccx, baseline(text, 608f, 28f), text);

            if (vals[i].isEmpty()) {
                text.setTypeface(sansBold());
                text.setTextAlign(Paint.Align.CENTER);
                text.setTextSize(36f);
                text.setColor(0xffffffff);
                c.drawText("–", ccx, baseline(text, 650f, 46f), text);
            } else {
                drawNumUnitCenter(c, ccx, 650f, 46f, vals[i], units[i], 36f, 21f, 0xffffffff, unitCol, 4f);
            }
        }
    }

    private void drawNumUnitCenter(Canvas c, float cx, float top, float lineH,
            String num, String unit, float numSize, float unitSize, int numCol, int unitCol, float gap) {
        text.setTypeface(sansBold());
        text.setTextSize(numSize);
        float nw = text.measureText(num);
        float uw = 0f;
        if (unit != null && !unit.isEmpty()) {
            text.setTypeface(sans());
            text.setTextSize(unitSize);
            uw = gap + text.measureText(unit);
        }
        float startX = cx - (nw + uw) * 0.5f;
        text.setTextAlign(Paint.Align.LEFT);
        text.setTypeface(sansBold());
        text.setTextSize(numSize);
        text.setColor(numCol);
        float base = baseline(text, top, lineH);
        c.drawText(num, startX, base, text);
        if (uw > 0f) {
            text.setTypeface(sans());
            text.setTextSize(unitSize);
            text.setColor(unitCol);
            c.drawText(unit, startX + nw + gap, base, text);
        }
    }

    private void drawHLine(Canvas c, float x0, float x1, float y, int col) {
        stroke.setShader(null);
        stroke.setPathEffect(null);
        stroke.setColor(col);
        stroke.setStrokeWidth(1f);
        c.drawLine(x0, y, x1, y, stroke);
    }
}
