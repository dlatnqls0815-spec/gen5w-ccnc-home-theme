package io.github.k8home;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import org.json.JSONObject;
import java.util.Locale;

/**
 * 1.0.50: K8 마이 드라이브 자동 위젯 네이티브 Android Canvas 렌더러(783x765 논리 좌표계).
 * split_panel.html 의 renderMyDrive()(클로드 A 디자인)와 터치 칸 좌표를 1:1 충실히 그린다.
 */
final class MyDriveRenderer {
    private static final Typeface SANS = Typeface.create("sans-serif", Typeface.NORMAL);
    private static final Typeface SANS_BOLD = Typeface.create("sans-serif", Typeface.BOLD);

    // 속도계: .md-spd left=20, top=126 + SVG 내부 중심 (180, 196), r=132, -128°..+128° (0°=위)
    private static final float SPD_CX = 20f + 180f;
    private static final float SPD_CY = 126f + 196f;
    private static final float SPD_R = 132f;
    private static final float SPD_A0 = -128f;
    private static final float SPD_A1 = 128f;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();
    private final Path path = new Path();

    MyDriveRenderer() {
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        text.setStyle(Paint.Style.FILL);
    }

    private float baseline(Paint p, float top, float lineH) {
        Paint.FontMetrics fm = p.getFontMetrics();
        return top + (lineH - (fm.descent - fm.ascent)) * 0.5f - fm.ascent;
    }

    private static float angFor(float val, float max) {
        float r = max > 0 ? val / max : 0f;
        if (r < 0f) r = 0f;
        if (r > 1f) r = 1f;
        return SPD_A0 + (SPD_A1 - SPD_A0) * r;
    }

    private static String fmtG(int milli) {
        return String.format(Locale.US, "%.2f", milli / 1000.0);
    }

    private String language;
    private String t(String ko, String en, String es) {
        return "es".equals(language) ? es : "en".equals(language) ? en : ko;
    }

    void draw(Canvas c, JSONObject d, boolean night, String lang, float extra) {
        language = lang;
        if (d == null) d = new JSONObject();
        JSONObject on = d.optJSONObject("on");
        if (on == null) on = new JSONObject();
        JSONObject pend = d.optJSONObject("pend");
        if (pend == null) pend = new JSONObject();
        JSONObject thr = d.optJSONObject("thr");
        if (thr == null) thr = new JSONObject();

        boolean conn = d.optBoolean("conn", false);
        boolean loaded = d.optBoolean("loaded", false);
        String halted = d.optString("halted", "");
        String mode = d.optString("mode", "");
        boolean custom = d.optBoolean("custom", false);
        String step = d.optString("step", "");
        String steer = d.optString("steer", "");
        String eng = d.optString("eng", "");
        boolean corner = d.optBoolean("corner", false);
        String save = d.optString("save", "");
        String note = d.optString("note", "");

        int subCol = night ? 0xffa9a7a4 : 0xfff4f2ef;

        // 1. 상단 타이틀 + 드라이브 모드 칩
        text.setTypeface(SANS);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(26f);
        text.setColor(night ? 0xffbdbab6 : 0xffffffff);
        c.drawText(t("K8 마이 드라이브", "K8 My Drive", "K8 My Drive"), 36f, baseline(text, 26f, 34f), text);

        String modeName = t("연결 안 됨", "Offline", "Sin conexión");
        int chipCol = 0xffe3e1dc;
        if (conn) {
            if ("6".equals(mode)) {
                modeName = custom ? t("마이 드라이브", "My Drive", "My Drive") : t("스마트", "Smart", "Smart");
                if (custom) chipCol = 0xff8cc8ff;
            } else if ("2".equals(mode)) {
                modeName = t("에코", "Eco", "Eco"); chipCol = 0xff8fd19e;
            } else if ("3".equals(mode)) {
                modeName = t("스포츠", "Sport", "Sport"); chipCol = 0xffff9a70;
            } else if (mode.isEmpty() || "?".equals(mode)) {
                modeName = t("모드 모름", "Unknown", "Sin modo");
            } else {
                modeName = t("커스텀 ", "Custom ", "Personal ") + mode;
            }
        }
        text.setTypeface(SANS);
        text.setTextSize(22f);
        float chipW = text.measureText(modeName) + 32f;
        rf.set(36f, 68f, 36f + chipW, 108f);
        if (!night) {
            fill.setShader(null);
            fill.setColor(0x3d000000);
            c.drawRoundRect(rf, 20f, 20f, fill);
        }
        stroke.setShader(null);
        stroke.setStrokeWidth(2f);
        stroke.setColor(chipCol);
        c.drawRoundRect(rf, 20f, 20f, stroke);
        text.setColor(chipCol);
        c.drawText(modeName, 36f + 16f, baseline(text, 68f, 40f), text);

        // 2. 상단 우측 자동 전환 토글 (495, 22, 256x92)
        boolean enabledOn = on.optBoolean("enabled", false);
        boolean enabledPend = pend.optBoolean("enabled", false);
        drawMasterSwitch(c, night, enabledOn, enabledPend, loaded);

        // 3. 속도계 (좌측)
        int spThr = Math.max(0, thr.optInt("speed", 0));
        int laThr = Math.max(0, thr.optInt("lat", 0));
        int peThr = Math.max(0, thr.optInt("pedal", 0));
        int kmh = conn ? d.optInt("kmh", -1) : -1;
        int lat = conn ? Math.abs(d.optInt("lat", 0)) : 0;
        int peak = conn ? Math.abs(d.optInt("peak", 0)) : 0;
        int pedal = conn ? d.optInt("pedal", -1) : -1;
        String dir = d.optString("dir", "");
        if (!"L".equals(dir) && !"R".equals(dir) && !"C".equals(dir)) dir = "";

        // The master stays at the top. The tile hit boxes in the 522 and
        // 540 layouts move with the tiles by 75% of the extra height.
        c.translate(0, extra * .375f);
        drawSpeedo(c, night, kmh, spThr, conn, conn && kmh >= 0, subCol);

        // 4. 오른쪽 계기 카드 2개 (횡G · 엑셀)
        c.translate(0, -extra * .125f);
        drawLatCard(c, night, lat, peak, laThr, dir, conn, subCol);
        c.translate(0, extra * .25f);
        drawPedalCard(c, night, pedal, peThr, conn, conn && pedal >= 0, subCol);

        // 5. 하단 항목 타일 3개 (서스펜션 · 핸들 · 엔진)
        c.translate(0, extra * .25f);
        boolean dimTiles = loaded && !enabledOn;
        int tileAlpha = dimTiles ? 178 : 255;
        int saveLayer = dimTiles ? c.saveLayerAlpha(0f, 490f, 783f, 700f, tileAlpha, Canvas.ALL_SAVE_FLAG) : -1;

        drawTile(c, night, 0, 36f, t("서스펜션", "Suspension", "Suspensión"),
                "firm".equals(step) ? t("스포츠", "Sport", "Sport") : "soft".equals(step) ? t("노멀", "Normal", "Normal") : "–",
                conn && "firm".equals(step),
                on.optBoolean("suspOn", false), pend.optBoolean("suspOn", false),
                halted.indexOf('S') >= 0, corner, t("코너", "Cornering", "En curva"), conn, loaded, subCol);
        drawTile(c, night, 1, 279f, t("핸들", "Steering", "Dirección"),
                "sport".equals(steer) ? t("스포츠", "Sport", "Sport") : "normal".equals(steer) ? t("노멀", "Normal", "Normal") : "–",
                conn && "sport".equals(steer),
                on.optBoolean("steerOn", false), pend.optBoolean("steerOn", false),
                halted.indexOf('H') >= 0, false, "", conn, loaded, subCol);
        drawTile(c, night, 2, 522f, t("엔진", "Engine", "Motor"),
                "sport".equals(eng) ? t("스포츠", "Sport", "Sport") : "eco".equals(eng) ? t("에코", "Eco", "Eco") : "normal".equals(eng) ? t("노멀", "Normal", "Normal") : "–",
                conn && "sport".equals(eng),
                on.optBoolean("engOn", false), pend.optBoolean("engOn", false),
                halted.indexOf('E') >= 0, false, "", conn, loaded, subCol);

        if (saveLayer >= 0) c.restoreToCount(saveLayer);

        // 6. 하단 한 줄 안내 (y=704)
        c.translate(0, extra * .25f);
        drawFooter(c, conn, loaded, enabledOn, mode, custom, halted, save, note, subCol);
    }

    private void drawMasterSwitch(Canvas c, boolean night, boolean isOn, boolean isPend, boolean loaded) {
        rf.set(495f, 22f, 495f + 256f, 22f + 92f);
        fill.setShader(null);
        // Solid RGB565 grays avoid the green bands produced by translucent round rects on KitKat.
        fill.setColor(night ? 0xff212021 : 0xff4a4a4a);
        c.drawRoundRect(rf, 46f, 46f, fill);

        if (isPend) {
            stroke.setColor(0x4d7fe0cf); stroke.setStrokeWidth(7f);
            c.drawRoundRect(rf, 46f, 46f, stroke);
            stroke.setColor(0xff7fe0cf); stroke.setStrokeWidth(3f);
            c.drawRoundRect(rf, 46f, 46f, stroke);
        } else {
            stroke.setStrokeWidth(2f);
            stroke.setColor(loaded && isOn ? 0xbf2fae9c : (night ? 0xff292829 : 0x1fffffff));
            c.drawRoundRect(rf, 46f, 46f, stroke);
        }

        text.setTypeface(SANS_BOLD);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(26f);
        text.setColor(0xffffffff);
        c.drawText(t("자동 전환", "Auto", "Auto"), 495f + 30f, baseline(text, 22f, 92f), text);

        drawSwitchPill(c, night, 495f + 256f - 22f - 84f, 22f + 23f, 84f, 46f, 36f, isOn, loaded);
    }

    private void drawSwitchPill(Canvas c, boolean night, float x, float y, float w, float h, float knob,
            boolean isOn, boolean loaded) {
        int alpha = loaded ? 255 : 90;
        fill.setShader(null);
        int bg = isOn ? 0xff2fae9c : (night ? 0xff4a4948 : 0x61000000);
        fill.setColor((bg & 0x00ffffff) | (((bg >>> 24) * alpha / 255) << 24));
        rf.set(x, y, x + w, y + h);
        c.drawRoundRect(rf, h * 0.5f, h * 0.5f, fill);

        float pad = (h - knob) * 0.5f;
        float kx = isOn ? (x + w - pad - knob * 0.5f) : (x + pad + knob * 0.5f);
        float ky = y + h * 0.5f;
        fill.setColor((alpha << 24) | 0x00ffffff);
        c.drawCircle(kx, ky, knob * 0.5f, fill);
    }

    private void drawSpeedo(Canvas c, boolean night, int kmh, int thr, boolean conn, boolean hasKmh, int subCol) {
        int max = 160;
        if (thr * 1.4f > max) max = Math.round(thr * 1.4f / 20f) * 20;
        boolean hot = hasKmh && thr > 0 && kmh >= thr;

        rf.set(SPD_CX - SPD_R, SPD_CY - SPD_R, SPD_CX + SPD_R, SPD_CY + SPD_R);
        stroke.setShader(null);
        stroke.setStrokeCap(Paint.Cap.ROUND);

        // 트랙 (Android drawArc 0° = 3시 방향 → a - 90°)
        stroke.setStrokeWidth(22f);
        stroke.setColor(night ? 0xff313031 : 0x4d000000);
        c.drawArc(rf, SPD_A0 - 90f, SPD_A1 - SPD_A0, false, stroke);

        // 스포츠 기준 구간
        if (hasKmh && thr > 0) {
            float ta = angFor(thr, max);
            stroke.setStrokeCap(Paint.Cap.BUTT);
            stroke.setStrokeWidth(22f);
            stroke.setColor(night ? 0x4dff8a5c : 0x6bff8a5c);
            c.drawArc(rf, ta - 90f, SPD_A1 - ta, false, stroke);
            stroke.setStrokeCap(Paint.Cap.ROUND);
        }

        // 눈금
        for (int v = 0; v <= max; v += 10) {
            boolean big = (v % 40) == 0;
            double rad = Math.toRadians(angFor(v, max) - 90f);
            float cos = (float) Math.cos(rad), sin = (float) Math.sin(rad);
            float r0 = SPD_R + 22f, r1 = SPD_R + (big ? 34f : 29f);
            stroke.setStrokeWidth(big ? 3f : 2f);
            stroke.setColor(big ? (night ? 0xff8d8a86 : 0xffffffff) : (night ? 0xff555351 : 0x99ffffff));
            c.drawLine(SPD_CX + r0 * cos, SPD_CY + r0 * sin, SPD_CX + r1 * cos, SPD_CY + r1 * sin, stroke);
        }

        // 현재 속도 호 + 글로우 + 끝점
        if (hasKmh && kmh > 0) {
            float a = angFor(kmh, max);
            float sweep = a - SPD_A0;
            int col = hot ? 0xffff8a5c : 0xff2fae9c;
            stroke.setColor((col & 0x00ffffff) | 0x47000000);
            stroke.setStrokeWidth(36f);
            c.drawArc(rf, SPD_A0 - 90f, sweep, false, stroke);
            stroke.setColor(col);
            stroke.setStrokeWidth(22f);
            c.drawArc(rf, SPD_A0 - 90f, sweep, false, stroke);

            double rad = Math.toRadians(a - 90f);
            fill.setShader(null);
            fill.setColor(0xffffffff);
            c.drawCircle(SPD_CX + SPD_R * (float) Math.cos(rad), SPD_CY + SPD_R * (float) Math.sin(rad), 8f, fill);
        }

        // 기준선 마커 + 숫자
        if (hasKmh && thr > 0) {
            float ta = angFor(thr, max);
            double rad = Math.toRadians(ta - 90f);
            float cos = (float) Math.cos(rad), sin = (float) Math.sin(rad);
            stroke.setColor(0xffffffff);
            stroke.setStrokeWidth(5f);
            c.drawLine(SPD_CX + (SPD_R - 20f) * cos, SPD_CY + (SPD_R - 20f) * sin,
                    SPD_CX + (SPD_R + 20f) * cos, SPD_CY + (SPD_R + 20f) * sin, stroke);
            text.setTypeface(SANS_BOLD);
            text.setTextSize(22f);
            text.setColor(0xffffffff);
            text.setTextAlign(ta > 20f ? Paint.Align.LEFT : ta < -20f ? Paint.Align.RIGHT : Paint.Align.CENTER);
            c.drawText(String.valueOf(thr), SPD_CX + (SPD_R + 44f) * cos, SPD_CY + (SPD_R + 44f) * sin + 8f, text);
        }

        // 중앙 속도 숫자 + km/h + 힌트 (left=40, w=320 → cx=200)
        float cx = 200f;
        text.setTypeface(SANS_BOLD);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(104f);
        text.setColor(hot ? 0xffff8a5c : 0xffffffff);
        c.drawText(hasKmh ? String.valueOf(kmh) : "–", cx, baseline(text, 250f, 110f), text);

        text.setTypeface(SANS);
        text.setTextSize(26f);
        text.setColor(subCol);
        c.drawText("km/h", cx, baseline(text, 360f, 32f), text);

        if (conn) {
            if (thr <= 0) {
                drawCenteredHint(c, cx, 436f, 22f, t("기준 없음", "No limit", "Sin límite"), null, null, subCol, 0xffffffff);
            } else if (!hasKmh) {
                drawCenteredHint(c, cx, 436f, 22f, t("스포츠 ", "Sport ", "Sport ") + thr + " km/h", null, null, subCol, 0xffffffff);
            } else if (hot) {
                drawCenteredHint(c, cx, 436f, 22f, null, t("스포츠 기준 넘음", "Sport active", "Sport activo"), null, subCol, 0xffff8a5c);
            } else {
                drawCenteredHint(c, cx, 436f, 22f, t("스포츠까지 ", "Sport in ", "Sport en "), String.valueOf(thr - kmh), " km/h", subCol, 0xffffffff);
            }
        }
    }

    private void drawCenteredHint(Canvas c, float cx, float top, float textSize, String p1, String bold, String p2,
            int normCol, int boldCol) {
        text.setTextSize(textSize);
        float w1 = 0f, wb = 0f, w2 = 0f;
        if (p1 != null) { text.setTypeface(SANS); w1 = text.measureText(p1); }
        if (bold != null) { text.setTypeface(SANS_BOLD); wb = text.measureText(bold); }
        if (p2 != null) { text.setTypeface(SANS); w2 = text.measureText(p2); }
        float x = cx - (w1 + wb + w2) * 0.5f;
        float base = baseline(text, top, 30f);
        text.setTextAlign(Paint.Align.LEFT);
        if (p1 != null) { text.setTypeface(SANS); text.setColor(normCol); c.drawText(p1, x, base, text); x += w1; }
        if (bold != null) { text.setTypeface(SANS_BOLD); text.setColor(boldCol); c.drawText(bold, x, base, text); x += wb; }
        if (p2 != null) { text.setTypeface(SANS); text.setColor(normCol); c.drawText(p2, x, base, text); }
    }

    private void drawLatCard(Canvas c, boolean night, int lat, int peak, int thr, String dir,
            boolean conn, int subCol) {
        float x = 404f, y = 136f, w = 347f, h = 160f;
        drawCardBg(c, night, x, y, w, h);

        boolean hot = conn && thr > 0 && lat >= thr;
        text.setTypeface(SANS_BOLD);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(25f);
        text.setColor(0xffffffff);
        c.drawText(t("횡G", "Lat G", "G lat."), x + 22f, baseline(text, y + 16f, 34f), text);

        // 상단 보조(방향 또는 최고)
        String pkTxt = !conn ? "" : !dir.isEmpty()
                ? ("L".equals(dir) && lat >= 30 ? t("◀ 왼쪽", "◀ L", "◀ Izq") : "R".equals(dir) && lat >= 30 ? t("오른쪽 ▶", "R ▶", "Der ▶") : "")
                : (t("최고 ", "Max ", "Máx ") + fmtG(peak));
        if (!pkTxt.isEmpty()) {
            text.setTypeface(SANS);
            text.setTextSize(22f);
            text.setColor(!dir.isEmpty() ? 0xffffc3a8 : 0xfff2c14e);
            c.drawText(pkTxt, x + 84f, baseline(text, y + 19f, 30f), text);
        }

        drawCardRightVal(c, x + w - 22f, y + 6f, conn ? fmtG(lat) : "–", "g", hot, subCol);

        // 트랙 (left=22..325, top=88, h=18)
        float tx = x + 22f, ty = y + 88f, tw = w - 44f, th = 18f;
        float gMax = Math.max(600f, thr * 1.6f);
        rf.set(tx, ty, tx + tw, ty + th);
        fill.setShader(null);
        fill.setColor(night ? 0xff313031 : 0x61000000);
        c.drawRoundRect(rf, 9f, 9f, fill);

        if (dir.isEmpty()) {
            if (conn && thr > 0) {
                float lx = tx + clamp01(thr / gMax) * tw;
                rf.set(lx, ty, tx + tw, ty + th);
                fill.setColor(night ? 0x38ff8a5c : 0x57ff8a5c);
                c.drawRoundRect(rf, 9f, 9f, fill);
            }
            if (conn && lat > 0) {
                float fw = clamp01(lat / gMax) * tw;
                rf.set(tx, ty, tx + fw, ty + th);
                fill.setColor(hot ? 0xffff8a5c : 0xff2fae9c);
                c.drawRoundRect(rf, 9f, 9f, fill);
            }
            if (conn && thr > 0) drawMarker(c, tx + clamp01(thr / gMax) * tw, ty);
            if (conn && peak > 0) drawPeakTri(c, tx + clamp01(peak / gMax) * tw, ty);
        } else {
            float mid = tx + tw * 0.5f;
            if (conn && thr > 0) {
                float off = clamp01(thr / gMax) * tw * 0.5f;
                fill.setColor(night ? 0x38ff8a5c : 0x57ff8a5c);
                rf.set(tx, ty, mid - off, ty + th); c.drawRoundRect(rf, 9f, 9f, fill);
                rf.set(mid + off, ty, tx + tw, ty + th); c.drawRoundRect(rf, 9f, 9f, fill);
            }
            if (conn && lat > 0) {
                float fw = clamp01(lat / gMax) * tw * 0.5f;
                fill.setColor(hot ? 0xffff8a5c : 0xff2fae9c);
                if ("R".equals(dir)) { rf.set(mid, ty, mid + fw, ty + th); c.drawRoundRect(rf, 9f, 9f, fill); }
                else if ("L".equals(dir)) { rf.set(mid - fw, ty, mid, ty + th); c.drawRoundRect(rf, 9f, 9f, fill); }
            }
            if (conn && thr > 0) {
                float off = clamp01(thr / gMax) * tw * 0.5f;
                drawMarker(c, mid - off, ty);
                drawMarker(c, mid + off, ty);
            }
            if (conn && peak > 0) {
                float off = clamp01(peak / gMax) * tw * 0.5f;
                drawPeakTri(c, mid - off, ty);
                drawPeakTri(c, mid + off, ty);
            }
            fill.setColor(0x99ffffff);
            c.drawRect(mid - 1f, ty - 6f, mid + 1f, ty + 24f, fill);
        }

        // 하단 안내 (top=118)
        float ey = y + 118f;
        text.setTypeface(SANS);
        text.setTextSize(21f);
        text.setColor(subCol);
        if (!dir.isEmpty()) {
            text.setTextAlign(Paint.Align.LEFT);
            c.drawText(t("좌", "L", "I"), tx, baseline(text, ey, 28f), text);
            text.setTextAlign(Paint.Align.RIGHT);
            c.drawText(t("우", "R", "D"), tx + tw, baseline(text, ey, 28f), text);
            if (conn) {
                String p1 = (thr > 0 ? t("스포츠 ", "Sport ", "Sport ") + fmtG(thr) : t("기준 없음", "No limit", "Sin límite")) + " · ";
                String p2 = t("최고 ", "Max ", "Máx ") + fmtG(peak);
                drawCenteredHint(c, tx + tw * 0.5f, ey, 21f, p1, p2, null, subCol, 0xfff2c14e);
            }
        } else if (conn) {
            text.setTextAlign(Paint.Align.LEFT);
            c.drawText(thr > 0 ? (t("스포츠 ", "Sport ", "Sport ") + fmtG(thr) + t("g 이상", "g +", "g +")) : t("기준 없음", "No limit", "Sin límite"), tx, baseline(text, ey, 28f), text);
        }
    }

    private void drawPedalCard(Canvas c, boolean night, int pedal, int thr, boolean conn, boolean hasPedal, int subCol) {
        float x = 404f, y = 314f, w = 347f, h = 160f;
        drawCardBg(c, night, x, y, w, h);

        boolean hot = hasPedal && thr > 0 && pedal >= thr;
        text.setTypeface(SANS_BOLD);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(25f);
        text.setColor(0xffffffff);
        c.drawText(t("엑셀", "Pedal", "Pedal"), x + 22f, baseline(text, y + 16f, 34f), text);

        drawCardRightVal(c, x + w - 22f, y + 6f, hasPedal ? String.valueOf(pedal) : "–", "%", hot, subCol);

        float tx = x + 22f, ty = y + 88f, tw = w - 44f, th = 18f;
        rf.set(tx, ty, tx + tw, ty + th);
        fill.setShader(null);
        fill.setColor(night ? 0xff313031 : 0x61000000);
        c.drawRoundRect(rf, 9f, 9f, fill);

        if (hasPedal && thr > 0) {
            float lx = tx + clamp01(thr / 100f) * tw;
            rf.set(lx, ty, tx + tw, ty + th);
            fill.setColor(night ? 0x38ff8a5c : 0x57ff8a5c);
            c.drawRoundRect(rf, 9f, 9f, fill);
        }
        if (hasPedal && pedal > 0) {
            float fw = clamp01(pedal / 100f) * tw;
            rf.set(tx, ty, tx + fw, ty + th);
            fill.setColor(hot ? 0xffff8a5c : 0xff2fae9c);
            c.drawRoundRect(rf, 9f, 9f, fill);
        }
        if (hasPedal && thr > 0) drawMarker(c, tx + clamp01(thr / 100f) * tw, ty);

        if (conn) {
            text.setTypeface(SANS);
            text.setTextAlign(Paint.Align.LEFT);
            text.setTextSize(21f);
            text.setColor(subCol);
            c.drawText(thr > 0 ? (t("스포츠 ", "Sport ", "Sport ") + thr + t("% 이상", "% +", "% +")) : t("기준 없음", "No limit", "Sin límite"), tx, baseline(text, y + 118f, 28f), text);
        }
    }

    private void drawCardBg(Canvas c, boolean night, float x, float y, float w, float h) {
        rf.set(x, y, x + w, y + h);
        fill.setShader(null);
        fill.setColor(night ? 0xff212021 : 0xff4a4a4a);
        c.drawRoundRect(rf, 18f, 18f, fill);
    }

    private void drawCardRightVal(Canvas c, float rightX, float topY, String val, String unit,
            boolean hot, int subCol) {
        text.setTypeface(SANS);
        text.setTextSize(24f);
        float uw = text.measureText(unit);

        text.setTypeface(SANS_BOLD);
        text.setTextSize(54f);
        float base = baseline(text, topY, 60f);
        text.setTextAlign(Paint.Align.RIGHT);
        text.setColor(hot ? 0xffff8a5c : 0xffffffff);
        c.drawText(val, rightX - uw - 6f, base, text);

        text.setTypeface(SANS);
        text.setTextSize(24f);
        text.setTextAlign(Paint.Align.RIGHT);
        text.setColor(subCol);
        c.drawText(unit, rightX, base, text);
    }

    private void drawMarker(Canvas c, float x, float ty) {
        fill.setShader(null);
        fill.setColor(0xffffffff);
        rf.set(x - 2f, ty - 8f, x + 2f, ty + 26f);
        c.drawRoundRect(rf, 2f, 2f, fill);
    }

    private void drawPeakTri(Canvas c, float x, float ty) {
        fill.setShader(null);
        fill.setColor(0xfff2c14e);
        path.reset();
        path.moveTo(x - 8f, ty - 20f);
        path.lineTo(x + 8f, ty - 20f);
        path.lineTo(x, ty - 8f);
        path.close();
        c.drawPath(path, fill);
    }

    private void drawTile(Canvas c, boolean night, int idx, float x, String name, String state,
            boolean sport, boolean isOn, boolean isPend, boolean stop, boolean corner, String cornerTxt,
            boolean conn, boolean loaded, int subCol) {
        float y = 500f, w = 225f, h = 182f;
        boolean off = loaded && !isOn;
        rf.set(x, y, x + w, y + h);
        fill.setShader(null);
        fill.setColor(night ? 0xff212021 : 0xff4a4a4a);
        c.drawRoundRect(rf, 18f, 18f, fill);

        if (sport) {
            fill.setShader(new LinearGradient(x, y, x, y + h * 0.7f, 0x57ff8a5c, 0x00ff8a5c, Shader.TileMode.CLAMP));
            c.drawRoundRect(rf, 18f, 18f, fill);
            fill.setShader(null);
        }

        if (isPend) {
            stroke.setColor(0x4d7fe0cf); stroke.setStrokeWidth(7f); c.drawRoundRect(rf, 18f, 18f, stroke);
            stroke.setColor(0xff7fe0cf); stroke.setStrokeWidth(3f); c.drawRoundRect(rf, 18f, 18f, stroke);
        } else if (sport) {
            stroke.setColor(0xffff8a5c); stroke.setStrokeWidth(3f); c.drawRoundRect(rf, 18f, 18f, stroke);
        } else {
            stroke.setColor(night ? 0xff292829 : 0x1affffff); stroke.setStrokeWidth(2f);
            c.drawRoundRect(rf, 18f, 18f, stroke);
        }

        // 아이콘 (18, 18, 44x44)
        drawTileIcon(c, idx, x + 18f, y + 18f, off ? 0x80ffffff : 0xffffffff);

        // 항목명
        text.setTypeface(SANS);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(23f);
        text.setColor(0xffffffff);
        float nameWidth = text.measureText(name);
        if (nameWidth > w - 80f) text.setTextSize(23f * (w - 80f) / nameWidth);
        c.drawText(name, x + 70f, baseline(text, y + 22f, 36f), text);

        // 상태 큰 글자
        text.setTypeface(SANS_BOLD);
        text.setTextSize(46f);
        text.setColor(sport ? 0xffff8a5c : off ? (night ? 0xff77746f : 0xffdcdad6) : 0xffffffff);
        c.drawText(conn ? state : "–", x + 20f, baseline(text, y + 70f, 54f), text);

        // 하단 상태 문구
        boolean showCorner = conn && corner && !isPend && !stop;
        String bt = !loaded ? "" : isPend ? t("저장 대기", "Pending", "Pendiente") : stop ? t("자동 멈춤", "Paused", "En pausa")
                : showCorner ? (cornerTxt + t(" 중", "", "")) : isOn ? t("자동 켬", "Auto on", "Auto sí") : t("자동 꺼짐", "Auto off", "Auto no");
        text.setTypeface(showCorner ? SANS_BOLD : SANS);
        text.setTextSize(21f);
        text.setColor(isPend ? 0xff7fe0cf : stop ? 0xffffb07a : showCorner ? 0xffff8a5c : subCol);
        float labelWidth = text.measureText(bt);
        if (labelWidth > w - 114f) text.setTextSize(21f * (w - 114f) / labelWidth);
        c.drawText(bt, x + 20f, baseline(text, y + 133f, 30f), text);

        // 타일 스위치 (right=16, top=128, 72x40, knob=30)
        drawSwitchPill(c, night, x + w - 16f - 72f, y + 128f, 72f, 40f, 30f, isOn, loaded);
    }

    private void drawTileIcon(Canvas c, int idx, float ox, float oy, int col) {
        int save = c.save();
        c.translate(ox, oy);
        stroke.setShader(null);
        stroke.setColor(col);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        fill.setShader(null);
        fill.setColor(col);
        if (idx == 0) {
            // 서스펜션 스프링
            stroke.setStrokeWidth(3f);
            c.drawLine(22f, 4f, 22f, 10f, stroke);
            c.drawLine(22f, 34f, 22f, 40f, stroke);
            c.drawLine(10f, 10f, 34f, 10f, stroke);
            c.drawLine(10f, 34f, 34f, 34f, stroke);
            path.reset();
            path.moveTo(12f, 14f); path.lineTo(32f, 18f); path.lineTo(12f, 22f); path.lineTo(32f, 26f); path.lineTo(12f, 30f);
            c.drawPath(path, stroke);
        } else if (idx == 1) {
            // 핸들
            stroke.setStrokeWidth(3.5f);
            c.drawCircle(22f, 22f, 17f, stroke);
            c.drawCircle(22f, 24f, 5f, fill);
            c.drawLine(5f, 20f, 17f, 20f, stroke);
            c.drawLine(27f, 20f, 39f, 20f, stroke);
            c.drawLine(22f, 29f, 22f, 39f, stroke);
        } else {
            // 엔진
            stroke.setStrokeWidth(3f);
            path.reset();
            path.moveTo(8f, 14f); path.lineTo(14f, 14f); path.lineTo(14f, 10f); path.lineTo(26f, 10f);
            path.lineTo(26f, 14f); path.lineTo(32f, 14f); path.lineTo(36f, 19f); path.lineTo(40f, 19f);
            path.lineTo(40f, 31f); path.lineTo(36f, 31f); path.lineTo(32f, 36f); path.lineTo(14f, 36f);
            path.lineTo(8f, 30f); path.close();
            c.drawPath(path, stroke);
            stroke.setStrokeWidth(2.5f);
            path.reset();
            path.moveTo(24f, 17f); path.lineTo(19f, 25f); path.lineTo(25f, 25f); path.lineTo(21f, 32f);
            c.drawPath(path, stroke);
        }
        c.restoreToCount(save);
    }

    private void drawFooter(Canvas c, boolean conn, boolean loaded, boolean enabledOn, String mode,
            boolean custom, String halted, String save, String note, int subCol) {
        String msg;
        int txtCol = subCol;
        int dotCol = 0xff2fae9c;
        if (!conn) {
            msg = t("마이 드라이브 모듈에 연결되지 않음", "My Drive disconnected", "My Drive sin conexión"); txtCol = 0xffffb07a; dotCol = 0xffff8a5c;
        } else if ("failed".equals(save)) {
            msg = t("저장하지 못해 차에 저장된 값으로 되돌렸습니다", "Save failed. Previous values restored", "Error al guardar. Valores restaurados"); txtCol = 0xffff8a5c; dotCol = 0xffff8a5c;
        } else if ("saving".equals(save)) {
            msg = t("저장 중…", "Saving…", "Guardando…"); txtCol = 0xff7fe0cf; dotCol = 0xff7fe0cf;
        } else if ("pending".equals(save)) {
            msg = ("excl".equals(note) ? t("서스펜션·핸들 자동은 하나만 켜집니다 · ", "Suspension or steering only · ", "Suspensión o dirección · ") : "") + t("1초 뒤 저장", "Saving in 1s", "Se guarda en 1 s");
            txtCol = 0xff7fe0cf; dotCol = 0xff7fe0cf;
        } else if ("saved".equals(save)) {
            msg = t("저장했습니다", "Saved", "Guardado"); txtCol = 0xff8fd19e;
        } else if (!halted.isEmpty()) {
            msg = t("자동 전환 멈춤 · 마이 드라이브 앱 › 도구 › 정지 해제", "Paused · My Drive › Tools › Resume", "Pausa · My Drive › Herramientas › Reanudar"); txtCol = 0xffffb07a; dotCol = 0xffff8a5c;
        } else if (loaded && !enabledOn) {
            msg = t("자동 전환이 꺼져 있습니다", "Auto switching off", "Cambio automático desactivado");
        } else if (!("6".equals(mode) && custom)) {
            msg = t("드라이브 모드가 마이 드라이브일 때만 자동 전환합니다", "Auto switching only in My Drive", "Cambio automático solo en My Drive");
        } else {
            msg = t("켜고 끄면 1초 뒤 자동 저장", "Changes saved after 1s", "Se guarda tras 1 s");
        }

        fill.setShader(null);
        fill.setColor(dotCol);
        c.drawCircle(36f + 5f, 704f + 20f, 5f, fill);

        text.setTypeface(SANS);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(23f);
        text.setColor(txtCol);
        c.drawText(msg, 36f + 22f, baseline(text, 704f, 40f), text);
    }

    private static float clamp01(float v) { return v < 0f ? 0f : v > 1f ? 1f : v; }
}
