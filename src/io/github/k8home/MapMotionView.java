package io.github.k8home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.View;

/**
 * 홈 지도 카드 위 네이티브 오버레이(순정 지도 TextureView 위에 같은 칸으로 얹고 터치는 받지 않는다).
 *
 * 실제 현대 ccNC 홈 지도 카드 비율(실측 기준: 지도 높이 h):
 * - 왼쪽 위: 현재 속도 숫자(높이 0.100h, 중심 cx=0.142h, top=0.108h).
 * - 왼쪽 속도 바로 아래: 과속단속·안전운행 표지판(원형/삼각 0.210h) + 바로 아래 중앙 정렬 거리(500 m).
 *   과속 경보 시 좌측 필 배경을 빨간색으로 강조.
 * - 오른쪽 위: 그다음 회전 뒤 카드(앞 카드와 오른쪽 끝 맞춤·왼쪽만 들여쓰기·더 어두운 배경, peek 0.140h) +
 *   현재 회전 앞 카드(오른쪽 여백 0.034h, 높이 0.265~0.295h, 5개 테마 × 주/야간 색상 실시간 연동).
 */
final class MapMotionView extends View {
    private final Paint speedBacking = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint speedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect digits = new Rect();
    private int kmh = -1;

    // 1.0.43 회전 안내
    static final int TURN_NONE = 0, TURN_STRAIGHT = 1, TURN_LEFT = 2, TURN_RIGHT = 3, TURN_KEEP_LEFT = 4,
        TURN_KEEP_RIGHT = 5, TURN_UTURN = 6, TURN_DEST = 7, TURN_OTHER = 8;
    private int turnKind = TURN_NONE, turnMeters = -1;
    private String turnName = "";
    private int nextKind = TURN_NONE, nextMeters = -1;
    private final RectF row = new RectF();
    private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint headPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint distPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint namePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path();
    private final RectF box = new RectF();

    // 1.0.45/1.0.46 과속단속·안전운행 경고 (왼쪽 현재 속도 바로 아래)
    static final int ALERT_NONE = 0, ALERT_SPEED_CAM = 1, ALERT_SIGNAL_SPEED = 2, ALERT_SCHOOL_CAM = 3,
        ALERT_NON_SPEED_CAM = 4, ALERT_SCHOOL_ZONE = 5, ALERT_SPEED_BUMP = 6, ALERT_SAFETY_OTHER = 7;
    private int alertKind = ALERT_NONE, alertLimit, alertMeters = -1;
    private boolean alertOver;
    private final RectF alertBox = new RectF();
    private final Paint signPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint signTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint alertDistPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint alertSubPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path signPath = new Path();
    private final Rect signBounds = new Rect();

    // 1.0.46: 5개 테마(none/christmas/capybara/cheesecat/citypop) × 주간/야간 실시간 색상 팔레트
    private String themeSeason = "none";
    private boolean themeDay;
    private int palFrontBg, palBackBg, palStroke, palArrow, palNextArrow, palText, palUnit, palSub;
    private int palAlertBg, palAlertStroke, palAlertText, palAlertSub;
    private static final int ALERT_OVER_BG = 0xECC62828, ALERT_OVER_STROKE = 0x88FFCDD2;
    private static final int SIGN_RED = 0xFFE53935, SIGN_YELLOW = 0xFFF5C33B, SIGN_INK = 0xFF1A1D21;

    MapMotionView(Context context) {
        super(context);
        setClickable(false);
        setFocusable(false);
        setWillNotDraw(false);
        speedPaint.setColor(Color.WHITE);
        speedPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        speedPaint.setShadowLayer(4f, 0f, 1f, 0xCC000000);
        boxPaint.setStyle(Paint.Style.FILL);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        headPaint.setStyle(Paint.Style.FILL);
        distPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        signTextPaint.setColor(SIGN_INK);
        signTextPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        signTextPaint.setTextAlign(Paint.Align.CENTER);
        alertDistPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        alertDistPaint.setTextAlign(Paint.Align.CENTER);
        alertSubPaint.setTextAlign(Paint.Align.CENTER);
        applyPalette();
    }

    /** 1.0.46: 현재 테마(season)와 주간 톤(dayTone)을 반영해 카드·화살표·글자·좌측 단속 필 색상을 맞춘다. */
    void setThemeStyle(String season, boolean dayTone) {
        String s = season == null || season.isEmpty() ? "none" : season;
        boolean d = !"none".equals(s) && dayTone;
        if (s.equals(themeSeason) && d == themeDay) return;
        themeSeason = s;
        themeDay = d;
        applyPalette();
        invalidate();
    }

    private void applyPalette() {
        if ("christmas".equals(themeSeason)) {
            if (themeDay) {
                setPal(0xFFEEF5FC, 0xF5DCE8F5, 0x66967840, 0xFF8F6D2C, 0xFF5B4828, 0xFF1A2636, 0xFF36455A, 0xFF4D5E74,
                    0xEBEEF5FC, 0x5C967840, 0xFF1A2636, 0xFF5B4828);
            } else {
                setPal(0xFF1A2438, 0xF2111826, 0x5AC6A76C, 0xFFE8CE96, 0xFFE4D6B8, 0xFFF7F3E9, 0xFFE4DCCA, 0xFFAEBCD0,
                    0xD4141D2E, 0x52C6A76C, 0xFFF7F3E9, 0xFFD4C5A2);
            }
        } else if ("capybara".equals(themeSeason)) {
            if (themeDay) {
                setPal(0xFFFAF3E8, 0xF5ECE0CE, 0x66B88234, 0xFFA6691E, 0xFF6E4A1E, 0xFF2D1E14, 0xFF4F3826, 0xFF6B533E,
                    0xEBFAF3E8, 0x5CB88234, 0xFF2D1E14, 0xFF6E4A1E);
            } else {
                setPal(0xFF281D16, 0xF21C1410, 0x5ECFA058, 0xFFF0C46C, 0xFFEAD4A8, 0xFFFAF2E4, 0xFFE8D8C0, 0xFFC8B49B,
                    0xD4211711, 0x55CFA058, 0xFFFAF2E4, 0xFFE0C69A);
            }
        } else if ("cheesecat".equals(themeSeason)) {
            if (themeDay) {
                setPal(0xFFF7F2FC, 0xF5E8DFF4, 0x66B48436, 0xFF9A7024, 0xFF654B22, 0xFF241A38, 0xFF42365C, 0xFF584C72,
                    0xEBF7F2FC, 0x5CB48436, 0xFF241A38, 0xFF654B22);
            } else {
                setPal(0xFF231B3E, 0xF217122A, 0x5ED6B064, 0xFFF5D278, 0xFFEAD8A8, 0xFFFAF4E8, 0xFFE4DCF2, 0xFFC4BAE0,
                    0xD41B1532, 0x55D6B064, 0xFFFAF4E8, 0xFFE5CFA0);
            }
        } else if ("citypop".equals(themeSeason)) {
            if (themeDay) {
                setPal(0xFFEEF7FC, 0xF5DAECF8, 0x66248A9E, 0xFF187286, 0xFF2E5C6E, 0xFF162238, 0xFF324860, 0xFF425A74,
                    0xEBEEF7FC, 0x5C248A9E, 0xFF162238, 0xFF187286);
            } else {
                setPal(0xFF1D1838, 0xF2131026, 0x5E4BB6C4, 0xFF6AE2EA, 0xFFB8EDF2, 0xFFEEF7FC, 0xFFD0E4F0, 0xFFB5BED8,
                    0xD416122C, 0x554BB6C4, 0xFFEEF7FC, 0xFF96DCE2);
            }
        } else {
            // 기본 ccNC (순정 D-map_guidance 톤: 불투명 깊은 네이비 앞 카드 + 더 어두운 뒤 카드 + 하늘색 화살표)
            setPal(0xFF213042, 0xF2172330, 0x2EFFFFFF, 0xFF35BAEE, 0xFFDCE7F2, 0xFFFFFFFF, 0xFFE2ECF5, 0xFFB8C7D6,
                0xCC16202C, 0x28FFFFFF, 0xFFFFFFFF, 0xFFC5D2DE);
        }
    }

    private void setPal(int frontBg, int backBg, int stroke, int arrowC, int nextArrowC, int textC, int unitC, int subC,
            int alertBg, int alertStroke, int alertText, int alertSub) {
        palFrontBg = frontBg;
        palBackBg = backBg;
        palStroke = stroke;
        palArrow = arrowC;
        palNextArrow = nextArrowC;
        palText = textC;
        palUnit = unitC;
        palSub = subC;
        palAlertBg = alertBg;
        palAlertStroke = alertStroke;
        palAlertText = alertText;
        palAlertSub = alertSub;
    }

    /** 순정 아이콘 번호 → 화살표 종류. 모르는 번호는 안내 글자(pn)로 고른다(실차 로그 2026-12-03·12-12). */
    static int turnKindFor(int ico, String pn) {
        switch (ico) {
            case 0: case 35: case 40: case 50: return TURN_STRAIGHT;   // 직진·IC / 고가차도·지하차도 진입 / 요금소
            case 1: return TURN_LEFT;
            case 2: return TURN_RIGHT;
            case 3: return TURN_KEEP_LEFT;    // 왼쪽 방향
            case 4: return TURN_KEEP_RIGHT;   // 오른쪽 방향
            case 5: return TURN_UTURN;
            case 103: case 115: return TURN_DEST;
            default: break;
        }
        String t = pn == null ? "" : pn.replace(" ", "");
        if (t.indexOf("U턴") >= 0 || t.indexOf("유턴") >= 0) return TURN_UTURN;
        if (t.indexOf("좌회전") >= 0) return TURN_LEFT;
        if (t.indexOf("우회전") >= 0) return TURN_RIGHT;
        if (t.indexOf("왼쪽") >= 0) return TURN_KEEP_LEFT;
        if (t.indexOf("오른쪽") >= 0) return TURN_KEEP_RIGHT;
        if (t.indexOf("직진") >= 0) return TURN_STRAIGHT;
        if (t.indexOf("목적지") >= 0 || t.indexOf("경유지") >= 0) return TURN_DEST;
        return TURN_OTHER;
    }

    /** 방면 이름(dn) → 없으면 교차로·시설 이름(pn, 좌회전 같은 회전 낱말이면 뺌) → 시설 종류(tn). */
    static String turnLabel(String pn, String dn, String tn) {
        if (dn != null && !dn.trim().isEmpty()) return dn.trim();
        String p = pn == null ? "" : pn.trim();
        if (!p.isEmpty() && !p.matches("(좌회전|우회전|직진|U ?턴|왼쪽 방향|오른쪽 방향)")) return p;
        return tn == null ? "" : tn.trim();
    }

    /** 1.0.43: 회전 안내. ico < 0 이면 숨김. 같으면 다시 그리지 않는다. */
    void setTurn(int ico, int meters, String pn, String dn, String tn) {
        int kind = ico < 0 || meters < 0 ? TURN_NONE : turnKindFor(ico, pn);
        String name = kind == TURN_NONE ? "" : turnLabel(pn, dn, tn);
        if (kind == turnKind && meters == turnMeters && name.equals(turnName)) return;
        turnKind = kind;
        turnMeters = kind == TURN_NONE ? -1 : meters;
        turnName = name;
        invalidate();
    }

    /** 그다음 회전(뒤 카드). ico < 0 이면 숨김, meters < 0 이면 화살표만. */
    void setNextTurn(int ico, int meters) {
        int kind = ico < 0 ? TURN_NONE : turnKindFor(ico, "");
        if (meters < 0) meters = -1;
        if (kind == nextKind && meters == nextMeters) return;
        nextKind = kind;
        nextMeters = kind == TURN_NONE ? -1 : meters;
        invalidate();
    }

    boolean hasTurn() {
        return turnKind != TURN_NONE;
    }

    /** 1.0.45/1.0.46: 과속단속·안전운행 경고(왼쪽 속도 바로 아래). kind <= 0 이면 숨김. 같으면 다시 그리지 않는다. */
    void setAlert(int kind, int speedLimit, int meters, int overSpeed) {
        if (kind <= ALERT_NONE || kind > ALERT_SAFETY_OTHER) {
            kind = ALERT_NONE;
            speedLimit = 0;
            meters = -1;
            overSpeed = 0;
        }
        int lim = Math.max(0, speedLimit);
        int m = meters < 0 ? -1 : meters;
        boolean over = overSpeed > 0 && lim > 0;
        if (kind == alertKind && lim == alertLimit && m == alertMeters && over == alertOver) return;
        alertKind = kind;
        alertLimit = lim;
        alertMeters = m;
        alertOver = over;
        invalidate();
    }

    boolean hasAlert() {
        return alertKind != ALERT_NONE;
    }

    /** 1487 → "1.5" + "km", 350 → "350" + "m"(10 m 단위). */
    static String[] formatDistance(int m) {
        if (m >= 10000) return new String[] { String.valueOf(Math.round(m / 1000f)), "km" };
        if (m >= 1000) return new String[] { String.valueOf(Math.round(m / 100f) / 10f).replace(".0", ""), "km" };
        return new String[] { String.valueOf(Math.max(0, Math.round(m / 10f) * 10)), "m" };
    }

    private boolean dark;

    /** test150: 홈 지도를 밝게 보정할 때(StockMapPreview.setLighten) 흰 숫자가 안 보여 어두운 숫자로. */
    void setDarkText(boolean on) {
        if (dark == on) return;
        dark = on;
        speedPaint.setColor(on ? 0xFF15181C : Color.WHITE);
        speedPaint.setShadowLayer(4f, 0f, 1f, on ? 0x99FFFFFF : 0xCC000000);
        invalidate();
    }

    /** 값이 같으면 다시 그리지 않는다. -1 이면 숨김. */
    void setSpeed(int kmh) {
        if (kmh == this.kmh) return;
        this.kmh = kmh;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        int h = getHeight();
        if (getWidth() <= 0 || h <= 0 || kmh < 0) return;
        String text = String.valueOf(kmh);
        // 실측 ccNC 비율: 숫자 실제 높이 0.100h, 위 0.108h, 아래 단속 표지판 중심(cx=0.142h)과 수직 중앙 정렬
        speedPaint.setTextSize(100f);
        speedPaint.getTextBounds("0", 0, 1, digits);
        float digitHeight = Math.max(1, digits.height());
        speedPaint.setTextSize(100f * (h * 0.100f) / digitHeight);
        speedPaint.getTextBounds(text, 0, text.length(), digits);
        float cx = h * 0.142f;
        float left = Math.max(h * 0.045f, cx - digits.width() / 2f);
        float top = h * 0.108f;
        if (dark || themeDay) {
            speedBacking.setColor(dark ? 0xDAFFFFFF : 0xBF101923);
            float pad = h * .019f;
            canvas.drawRect(left - pad, top - pad, left + digits.width() + pad,
                    top + digits.height() + pad, speedBacking);
        }
        canvas.drawText(text, left - digits.left, top - digits.top, speedPaint);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        drawAlert(canvas);
        drawTurn(canvas);
    }

    /**
     * 1.0.46: 실제 ccNC 홈 지도 카드와 같은 오른쪽 위 계단형 회전 카드.
     * - 뒤 카드(그다음 회전): 앞 카드와 오른쪽 끝을 맞추고 왼쪽만 안으로 들여쓰기 + 앞보다 어두운 배경.
     * - 앞 카드(현재 회전): 5개 테마 × 주/야간 팔레트 연동.
     */
    private void drawTurn(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0 || turnKind == TURN_NONE) return;
        float marginR = h * 0.034f, topMargin = h * 0.070f, peek = h * 0.140f;
        String[] dist = formatDistance(turnMeters);
        distPaint.setColor(palText);
        unitPaint.setColor(palUnit);
        namePaint.setColor(palSub);
        distPaint.setTextSize(h * 0.125f);
        unitPaint.setTextSize(h * 0.068f);
        namePaint.setTextSize(h * 0.054f);

        float padX = h * 0.044f, padY = h * 0.034f, icon = h * 0.150f, iconGap = h * 0.036f;
        float unitGap = h * 0.012f;
        float distW = distPaint.measureText(dist[0]) + unitGap + unitPaint.measureText(dist[1]);
        float maxText = w * 0.45f - padX * 2f - icon - iconGap;
        String name = turnName.isEmpty() ? "" : TextUtils.ellipsize(turnName, new android.text.TextPaint(namePaint),
            maxText, TextUtils.TruncateAt.END).toString();
        float textW = Math.min(maxText, Math.max(distW, namePaint.measureText(name)));
        float boxH = name.isEmpty() ? h * 0.265f : h * 0.295f;
        float boxW = Math.max(h * 0.62f, padX + icon + iconGap + textW + padX * 1.15f);
        boolean next = nextKind != TURN_NONE;
        float top = topMargin + (next ? peek : 0f);
        box.set(w - marginR - boxW, top, w - marginR, top + boxH);
        float r = h * 0.048f;

        if (next) {
            drawNext(canvas, box, topMargin, peek, r, h);
            distPaint.setColor(palText);
            unitPaint.setColor(palUnit);
            distPaint.setTextSize(h * 0.125f);
            unitPaint.setTextSize(h * 0.068f);
        }

        // 앞 카드(현재 회전)
        boxPaint.setStyle(Paint.Style.FILL);
        boxPaint.setColor(palFrontBg);
        canvas.drawRoundRect(box, r, r, boxPaint);
        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(Math.max(1f, h * 0.0032f));
        boxPaint.setColor(palStroke);
        canvas.drawRoundRect(box, r, r, boxPaint);
        boxPaint.setStyle(Paint.Style.FILL);

        linePaint.setColor(palArrow);
        headPaint.setColor(palArrow);
        drawArrow(canvas, turnKind, box.left + padX, box.centerY() - icon / 2f, icon);

        float tx = box.left + padX + icon + iconGap;
        Paint.FontMetrics dm = distPaint.getFontMetrics();
        if (name.isEmpty()) {
            float distBase = box.centerY() - (dm.ascent + dm.descent) / 2f;
            canvas.drawText(dist[0], tx, distBase, distPaint);
            canvas.drawText(dist[1], tx + distPaint.measureText(dist[0]) + unitGap, distBase, unitPaint);
        } else {
            float distBase = box.top + padY - dm.ascent * 0.90f;
            canvas.drawText(dist[0], tx, distBase, distPaint);
            canvas.drawText(dist[1], tx + distPaint.measureText(dist[0]) + unitGap, distBase, unitPaint);
            Paint.FontMetrics nm = namePaint.getFontMetrics();
            canvas.drawText(name, tx, box.bottom - padY - nm.descent, namePaint);
        }
    }

    /**
     * 그다음 회전 = 실제 ccNC 처럼 앞 카드와 오른쪽 끝을 맞추고 왼쪽만 들여쓴 뒤 카드(앞보다 어두운 톤).
     */
    private void drawNext(Canvas canvas, RectF front, float top, float peek, float r, int h) {
        String[] d = nextMeters < 0 ? new String[] { "", "" } : formatDistance(nextMeters);
        distPaint.setColor(palNextArrow);
        unitPaint.setColor(palSub);
        distPaint.setTextSize(h * 0.072f);
        unitPaint.setTextSize(h * 0.050f);
        float padX = h * 0.036f, icon = peek * 0.56f, iconGap = h * 0.022f, unitGap = h * 0.009f;
        float textW = d[0].isEmpty() ? 0f : (distPaint.measureText(d[0]) + unitGap + unitPaint.measureText(d[1]));
        float needW = padX + icon + (textW > 0f ? iconGap + textW : 0f) + padX * 1.15f;
        float maxW = Math.max(needW, front.width() - h * 0.075f);
        float rowW = Math.min(front.width() - h * 0.040f, Math.max(needW, maxW * 0.88f));
        if (needW > rowW) rowW = Math.min(front.width(), needW);
        row.set(front.right - rowW, top, front.right, front.top + r * 1.5f);

        boxPaint.setStyle(Paint.Style.FILL);
        boxPaint.setColor(palBackBg);
        canvas.drawRoundRect(row, r, r, boxPaint);
        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(Math.max(1f, h * 0.0028f));
        boxPaint.setColor(palStroke);
        canvas.drawRoundRect(row, r, r, boxPaint);
        boxPaint.setStyle(Paint.Style.FILL);

        float ix = row.left + padX;
        linePaint.setColor(palNextArrow);
        headPaint.setColor(palNextArrow);
        drawArrow(canvas, nextKind, ix, top + (peek - icon) / 2f, icon);
        if (!d[0].isEmpty()) {
            float tx = ix + icon + iconGap;
            Paint.FontMetrics fm = distPaint.getFontMetrics();
            float base = top + peek / 2f - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(d[0], tx, base, distPaint);
            canvas.drawText(d[1], tx + distPaint.measureText(d[0]) + unitGap, base, unitPaint);
        }
    }

    /**
     * 1.0.46: 실제 ccNC 홈 지도 카드와 같은 왼쪽 속도 바로 아래 과속단속·안전운행 세로 필.
     * - 위: 원형 제한속도 표지판(0.210h) 또는 노란 삼각 주의 표지판
     * - 아래: 중앙 정렬 남은 거리("500 m" / "서행"), 비속도 주의 표지판은 짧은 1줄 라벨("방지턱"/"보호구역") 추가
     * - 과속 경보 중: 필 배경을 선명한 빨간색(#ECC62828)으로 강조.
     */
    private void drawAlert(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0 || alertKind == ALERT_NONE) return;
        float sign = h * 0.210f, padX = h * 0.028f, padY = h * 0.024f;
        float distGap = h * 0.020f, subGap = h * 0.010f;

        String distText = "";
        if (alertMeters > 0) {
            String[] d = formatDistance(alertMeters);
            distText = d[0] + " " + d[1];
        } else if (alertMeters == 0 && (alertKind == ALERT_SCHOOL_ZONE || alertKind == ALERT_SCHOOL_CAM)) {
            distText = "서행";
        }
        String subText = alertShortLabel(alertKind, alertLimit);

        alertDistPaint.setTextSize(h * 0.056f);
        alertSubPaint.setTextSize(h * 0.040f);
        boolean school = alertKind == ALERT_SCHOOL_CAM || alertKind == ALERT_SCHOOL_ZONE;
        alertDistPaint.setColor(alertOver ? Color.WHITE : palAlertText);
        alertSubPaint.setColor(alertOver ? 0xFFFFEBEE : (school && !themeDay ? 0xFFFFE082 : palAlertSub));

        Paint.FontMetrics dm = alertDistPaint.getFontMetrics();
        Paint.FontMetrics sm = alertSubPaint.getFontMetrics();
        float distH = distText.isEmpty() ? 0f : (dm.descent - dm.ascent);
        float subH = subText.isEmpty() ? 0f : (sm.descent - sm.ascent);
        float distW = distText.isEmpty() ? 0f : alertDistPaint.measureText(distText);
        float subW = subText.isEmpty() ? 0f : alertSubPaint.measureText(subText);

        float pillW = Math.max(sign + padX * 2f, Math.max(distW, subW) + padX * 1.8f);
        float pillH = padY + sign + (distH > 0f ? distGap + distH : 0f) + (subH > 0f ? subGap + subH : 0f) + padY;
        float cx = Math.max(h * 0.032f + pillW / 2f, h * 0.142f);
        float pillTop = kmh >= 0 ? h * 0.246f : h * 0.068f;
        if (pillTop + pillH > h - h * 0.03f) pillTop = Math.max(h * 0.04f, h - h * 0.03f - pillH);
        alertBox.set(cx - pillW / 2f, pillTop, cx + pillW / 2f, pillTop + pillH);

        float r = h * 0.044f;
        boxPaint.setStyle(Paint.Style.FILL);
        boxPaint.setColor(alertOver ? ALERT_OVER_BG : palAlertBg);
        canvas.drawRoundRect(alertBox, r, r, boxPaint);
        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(Math.max(1f, h * (alertOver ? 0.0042f : 0.0030f)));
        boxPaint.setColor(alertOver ? ALERT_OVER_STROKE : (school ? 0x88F5C33B : palAlertStroke));
        canvas.drawRoundRect(alertBox, r, r, boxPaint);
        boxPaint.setStyle(Paint.Style.FILL);

        float signTop = alertBox.top + padY;
        drawAlertBadge(canvas, cx - sign / 2f, signTop, sign);

        float curY = signTop + sign;
        if (!distText.isEmpty()) {
            curY += distGap;
            canvas.drawText(distText, cx, curY - dm.ascent, alertDistPaint);
            curY += distH;
        }
        if (!subText.isEmpty()) {
            curY += subGap;
            canvas.drawText(subText, cx, curY - sm.ascent, alertSubPaint);
        }
    }

    /** 속도 카메라는 표지판+거리만 깔끔하게(실차 ccNC 동일), 비속도·삼각 주의 표지판은 짧은 1줄 라벨 표시. */
    private static String alertShortLabel(int kind, int limit) {
        if ((kind == ALERT_SPEED_CAM || kind == ALERT_SIGNAL_SPEED || kind == ALERT_SCHOOL_CAM) && limit > 0) return "";
        switch (kind) {
            case ALERT_NON_SPEED_CAM: return "신호단속";
            case ALERT_SCHOOL_ZONE: return "보호구역";
            case ALERT_SPEED_BUMP: return "방지턱";
            default: return "안전주의";
        }
    }

    /** 과속단속 표지판(빨간 원+숫자, 신호등 배지)·비과속 카메라·노란 삼각 주의 표지판 벡터 드로잉. */
    private void drawAlertBadge(Canvas c, float x, float y, float s) {
        float cx = x + s * 0.5f, cy = y + s * 0.5f;
        if ((alertKind == ALERT_SPEED_CAM || alertKind == ALERT_SIGNAL_SPEED || alertKind == ALERT_SCHOOL_CAM) && alertLimit > 0) {
            float radius = s * 0.48f;
            if (alertKind == ALERT_SCHOOL_CAM) {
                signPaint.setStyle(Paint.Style.FILL);
                signPaint.setColor(SIGN_YELLOW);
                c.drawCircle(cx, cy, s * 0.51f, signPaint);
                radius = s * 0.445f;
            }
            signPaint.setStyle(Paint.Style.FILL);
            signPaint.setColor(SIGN_RED);
            c.drawCircle(cx, cy, radius, signPaint);
            signPaint.setColor(Color.WHITE);
            c.drawCircle(cx, cy, radius * 0.74f, signPaint);
            String num = String.valueOf(alertLimit);
            signTextPaint.setColor(SIGN_INK);
            signTextPaint.setTextSize(s * (num.length() >= 3 ? 0.34f : 0.44f));
            signTextPaint.getTextBounds(num, 0, num.length(), signBounds);
            c.drawText(num, cx, cy - (signBounds.top + signBounds.bottom) / 2f, signTextPaint);
            // 신호·과속 / 어린이보호 단속은 오른쪽 위에 작은 3색 신호등 배지
            if (alertKind == ALERT_SIGNAL_SPEED || alertKind == ALERT_SCHOOL_CAM) {
                float pw = s * 0.21f, ph = s * 0.44f;
                float px = x + s - pw * 0.80f, py = y - s * 0.02f;
                signPaint.setStyle(Paint.Style.FILL);
                signPaint.setColor(0xFF181C20);
                c.drawRoundRect(new RectF(px, py, px + pw, py + ph), pw * 0.45f, pw * 0.45f, signPaint);
                float dotR = pw * 0.26f, dcx = px + pw * 0.5f;
                signPaint.setColor(0xFFFF5252);
                c.drawCircle(dcx, py + ph * 0.23f, dotR, signPaint);
                signPaint.setColor(0xFFFFD740);
                c.drawCircle(dcx, py + ph * 0.50f, dotR, signPaint);
                signPaint.setColor(0xFF69F0AE);
                c.drawCircle(dcx, py + ph * 0.77f, dotR, signPaint);
            }
            return;
        }
        if (alertKind == ALERT_NON_SPEED_CAM) {
            signPaint.setStyle(Paint.Style.FILL);
            signPaint.setColor(SIGN_RED);
            c.drawCircle(cx, cy, s * 0.48f, signPaint);
            signPaint.setColor(0xFF1F2A36);
            c.drawCircle(cx, cy, s * 0.37f, signPaint);
            signPaint.setColor(Color.WHITE);
            c.drawRoundRect(new RectF(cx - s * 0.22f, cy - s * 0.11f, cx + s * 0.22f, cy + s * 0.16f), s * 0.05f, s * 0.05f, signPaint);
            c.drawRoundRect(new RectF(cx - s * 0.09f, cy - s * 0.18f, cx + s * 0.09f, cy - s * 0.08f), s * 0.03f, s * 0.03f, signPaint);
            signPaint.setColor(0xFF1F2A36);
            c.drawCircle(cx, cy + s * 0.025f, s * 0.085f, signPaint);
            return;
        }
        // 안전운행 주의: 노란 삼각 표지판(어린이 보호구역 · 과속방지턱 · 일반 주의)
        signPath.reset();
        signPath.moveTo(cx, y + s * 0.07f);
        signPath.lineTo(x + s * 0.93f, y + s * 0.89f);
        signPath.lineTo(x + s * 0.07f, y + s * 0.89f);
        signPath.close();
        signPaint.setStrokeJoin(Paint.Join.ROUND);
        signPaint.setStyle(Paint.Style.FILL_AND_STROKE);
        signPaint.setStrokeWidth(s * 0.09f);
        signPaint.setColor(SIGN_YELLOW);
        c.drawPath(signPath, signPaint);
        signPaint.setStyle(Paint.Style.STROKE);
        signPaint.setStrokeWidth(s * 0.045f);
        signPaint.setColor(SIGN_INK);
        c.drawPath(signPath, signPaint);
        signPaint.setStyle(Paint.Style.FILL);
        signPaint.setColor(SIGN_INK);
        if (alertKind == ALERT_SPEED_BUMP) {
            c.drawRect(x + s * 0.22f, y + s * 0.76f, x + s * 0.78f, y + s * 0.82f, signPaint);
            c.drawArc(new RectF(cx - s * 0.20f, y + s * 0.56f, cx + s * 0.20f, y + s * 0.96f), 180f, 180f, true, signPaint);
        } else if (alertKind == ALERT_SCHOOL_ZONE) {
            c.drawCircle(cx - s * 0.08f, y + s * 0.44f, s * 0.065f, signPaint);
            c.drawRoundRect(new RectF(cx - s * 0.14f, y + s * 0.53f, cx - s * 0.02f, y + s * 0.79f), s * 0.03f, s * 0.03f, signPaint);
            c.drawCircle(cx + s * 0.10f, y + s * 0.51f, s * 0.055f, signPaint);
            c.drawRoundRect(new RectF(cx + s * 0.05f, y + s * 0.59f, cx + s * 0.15f, y + s * 0.79f), s * 0.03f, s * 0.03f, signPaint);
        } else {
            c.drawRoundRect(new RectF(cx - s * 0.045f, y + s * 0.34f, cx + s * 0.045f, y + s * 0.64f), s * 0.03f, s * 0.03f, signPaint);
            c.drawCircle(cx, y + s * 0.74f, s * 0.052f, signPaint);
        }
    }

    /** 0~1 칸(크기 s) 안에 화살표. 굵은 선 + 채운 머리(차 계기판 TBT 와 같은 모양). */
    private void drawArrow(Canvas c, int kind, float x, float y, float s) {
        linePaint.setStrokeWidth(s * 0.135f);
        arrow.reset();
        switch (kind) {
            case TURN_STRAIGHT:
                line(c, x, y, s, 0.5f, 0.92f, 0.5f, 0.36f);
                head(c, x, y, s, 0.5f, 0.08f, -90f);
                break;
            case TURN_LEFT: case TURN_RIGHT: {
                float d = kind == TURN_RIGHT ? 1f : -1f;
                arrow.moveTo(x + s * (0.5f - 0.16f * d), y + s * 0.92f);
                arrow.lineTo(x + s * (0.5f - 0.16f * d), y + s * 0.52f);
                arrow.quadTo(x + s * (0.5f - 0.16f * d), y + s * 0.42f, x + s * (0.5f - 0.06f * d), y + s * 0.42f);
                arrow.lineTo(x + s * (0.5f + 0.2f * d), y + s * 0.42f);
                c.drawPath(arrow, linePaint);
                head(c, x, y, s, 0.5f + 0.42f * d, 0.42f, d > 0 ? 0f : 180f);
                break;
            }
            case TURN_KEEP_LEFT: case TURN_KEEP_RIGHT: {
                float d = kind == TURN_KEEP_RIGHT ? 1f : -1f;
                arrow.moveTo(x + s * (0.5f - 0.1f * d), y + s * 0.92f);
                arrow.lineTo(x + s * (0.5f - 0.1f * d), y + s * 0.62f);
                arrow.lineTo(x + s * (0.5f + 0.14f * d), y + s * 0.38f);
                c.drawPath(arrow, linePaint);
                head(c, x, y, s, 0.5f + 0.3f * d, 0.2f, d > 0 ? -45f : -135f);
                break;
            }
            case TURN_UTURN:
                arrow.moveTo(x + s * 0.66f, y + s * 0.92f);
                arrow.lineTo(x + s * 0.66f, y + s * 0.4f);
                arrow.cubicTo(x + s * 0.66f, y + s * 0.12f, x + s * 0.3f, y + s * 0.12f, x + s * 0.3f, y + s * 0.4f);
                arrow.lineTo(x + s * 0.3f, y + s * 0.56f);
                c.drawPath(arrow, linePaint);
                head(c, x, y, s, 0.3f, 0.84f, 90f);
                break;
            case TURN_DEST:
                line(c, x, y, s, 0.3f, 0.92f, 0.3f, 0.12f);
                arrow.moveTo(x + s * 0.3f, y + s * 0.1f);
                arrow.lineTo(x + s * 0.82f, y + s * 0.26f);
                arrow.lineTo(x + s * 0.3f, y + s * 0.44f);
                arrow.close();
                c.drawPath(arrow, headPaint);
                break;
            default:   // 모르는 안내: 점(방향을 지어내지 않는다)
                linePaint.setStrokeWidth(s * 0.08f);
                c.drawCircle(x + s * 0.5f, y + s * 0.5f, s * 0.3f, linePaint);
                c.drawCircle(x + s * 0.5f, y + s * 0.5f, s * 0.12f, headPaint);
                break;
        }
    }

    private void line(Canvas c, float x, float y, float s, float x1, float y1, float x2, float y2) {
        c.drawLine(x + s * x1, y + s * y1, x + s * x2, y + s * y2, linePaint);
    }

    /** (tx, ty) 끝을 향한 채운 삼각형 머리. deg: 0 = 오른쪽, -90 = 위. */
    private void head(Canvas c, float x, float y, float s, float tx, float ty, float deg) {
        double a = Math.toRadians(deg);
        float len = s * 0.34f, half = s * 0.22f;
        float px = x + s * tx, py = y + s * ty;
        float bx = px - (float) Math.cos(a) * len, by = py - (float) Math.sin(a) * len;
        float nx = (float) -Math.sin(a) * half, ny = (float) Math.cos(a) * half;
        Path p = new Path();
        p.moveTo(px, py);
        p.lineTo(bx + nx, by + ny);
        p.lineTo(bx - nx, by - ny);
        p.close();
        c.drawPath(p, headPaint);
    }
}
