package io.github.k8home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/**
 * 홈 지도 카드 위 네이티브 오버레이(순정 지도 TextureView 위에 같은 칸으로 얹고 터치는 받지 않는다).
 *
 * 실제 현대 ccNC 홈 지도 카드 비율(실측 기준: 지도 높이 h):
 * - 좌측 공통 컬럼(marginL=0.034h, 폭 0.266h, 우측 끝 0.300h, 중심 cx=0.167h — 우측 TBT 카드 marginR=0.034h 와 대칭):
 *   · 왼쪽 위: 현재 속도 숫자(높이 0.100h, top=0.108h, 컬럼 중심 cx=0.167h 정렬).
 *   · 왼쪽 속도 바로 아래: 과속단속·안전운행 표지판(원형/삼각 0.210h, 좌우 패딩 0.028h) + 중앙 정렬 거리(500 m).
 *   · 왼쪽 아래: 2D 지도 축척 버튼(같은 좌우 시작·끝선 0.034h..0.300h).
 *   과속 경보 시 지도 내부 전체 빨간색 깜빡임(MapOverspeedView) + 좌측 필 강조.
 * - 오른쪽 위: 그다음 회전 뒤 카드(앞 카드와 오른쪽 끝 맞춤·왼쪽만 들여쓰기·더 어두운 배경, peek 0.140h) +
 *   현재 회전 앞 카드(오른쪽 여백 0.034h, 높이 0.265~0.295h, 5개 테마 × 주/야간 색상 실시간 연동).
 */
final class MapMotionView extends View {
    /** 1.0.142: 지도 좌·우 바깥 여백 및 좌측 컬럼(속도·과속/경고 카드·축척 버튼) 공통 기준 비율. */
    static final float EDGE_MARGIN_RATIO = 0.034f;
    static final float LEFT_COL_W_RATIO = 0.266f;
    static final float LEFT_COL_CX_RATIO = EDGE_MARGIN_RATIO + LEFT_COL_W_RATIO * 0.5f;

    static float leftColumnLeft(float h) { return h * EDGE_MARGIN_RATIO; }
    static float leftColumnWidth(float h) { return h * LEFT_COL_W_RATIO; }
    static float leftColumnRight(float h) { return h * (EDGE_MARGIN_RATIO + LEFT_COL_W_RATIO); }
    static float leftColumnCenterX(float h) { return h * LEFT_COL_CX_RATIO; }

    private final Paint speedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect digits = new Rect();
    private int kmh = -1;
    private String speedText = "";

    // 1.0.43 회전 안내
    static final int TURN_NONE = 0, TURN_STRAIGHT = 1, TURN_LEFT = 2, TURN_RIGHT = 3, TURN_KEEP_LEFT = 4,
        TURN_KEEP_RIGHT = 5, TURN_UTURN = 6, TURN_DEST = 7, TURN_OTHER = 8;
    private int turnKind = TURN_NONE, turnMeters = -1;
    private String turnName = "";
    /** 1.0.65: 다음 차선 안내 교차로의 차선별 방향(TURN_*)과 valid(2 추천 · 1 경로 · 3 경로 아님). 없으면 null. */
    private int[][] laneKinds, laneValid;
    private String laneKey = "";
    private final Runnable expireLanes = new Runnable() {
        @Override public void run() { setLanes(""); }
    };

    // 조회가 멎어도 이전 교차로의 차선이 화면에 남지 않게 한다.
    // 1.0.65: "1353,01,01,0302 120" = 차선별 "ico+valid" 쌍(쉼표로 차선 구분) + 교차로까지 남은 m(-1 모름).
    // 회전이 아닌 교차로(직진)도 오고, 순정 내비처럼 지도 아래 가운데에 그린다.
    void setLanes(String spec) {
        removeCallbacks(expireLanes);
        int sp = spec.lastIndexOf(' ');
        String pairs = sp > 0 ? spec.substring(0, sp) : "";
        int[][] kinds = null, valid = null;
        if (!pairs.isEmpty()) {
            String[] cells = pairs.split(",", -1);
            if (cells.length >= 2 && cells.length <= 8) {
                kinds = new int[cells.length][];
                valid = new int[cells.length][];
                for (int i = 0; i < cells.length && kinds != null; i++) {
                    String c = cells[i];
                    if ((c.length() & 1) != 0) { kinds = null; break; }
                    int[] k = new int[c.length() / 2], v = new int[c.length() / 2];
                    int m = 0;
                    for (int j = 0; j + 1 < c.length(); j += 2) {
                        char a = c.charAt(j), b = c.charAt(j + 1);
                        if (a < '0' || a > '9' || b < '1' || b > '3') { kinds = null; break; }
                        int kind = turnKindFor(a - '0', "");
                        if (kind == TURN_NONE || kind == TURN_OTHER || kind == TURN_DEST) continue;
                        int val = b - '0';
                        // 같은 방향이 중복되면 더 강한 강조(2 추천 > 1 경로 > 3 일반)만 남긴다.
                        int dup = -1;
                        for (int q = 0; q < m; q++) if (k[q] == kind) { dup = q; break; }
                        if (dup >= 0) {
                            if ((val == 2 && v[dup] != 2) || (val == 1 && v[dup] == 3)) v[dup] = val;
                            continue;
                        }
                        k[m] = kind;
                        v[m++] = val;
                    }
                    if (kinds == null) break;
                    kinds[i] = java.util.Arrays.copyOf(k, m);
                    valid[i] = java.util.Arrays.copyOf(v, m);
                }
            }
        }
        if (kinds == null) pairs = "";
        if (!pairs.isEmpty()) postDelayed(expireLanes, 2400);
        if (pairs.equals(laneKey)) return;
        laneKey = pairs;
        laneKinds = pairs.isEmpty() ? null : kinds;
        laneValid = pairs.isEmpty() ? null : valid;
        invalidate();
    }

    private int nextKind = TURN_NONE, nextMeters = -1;
    private final RectF row = new RectF();
    private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint headPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint distPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint namePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    /**
     * 1.0.131: 회전 카드 방면 이름이 칸보다 길면 "…" 대신 흐르게. 길 때만 움직이고(짧으면 다시 그리기 0번),
     * 처음에 MARQ_HOLD_MS 멈춘 뒤 MARQ_FRAME_MS 간격으로 한 바퀴 흐르고 다시 멈추기를 되풀이한다.
     * 1.0.196(사용자 2026-12-28): 달릴 때는 계속 흐른다(지도가 어차피 계속 다시 그려져 부하가 거의 같다: 에뮬레이터 32%/32%).
     * 서 있을 때는 MARQ_LOOPS 번만 흐르고 "…"으로 잘라 멈춘다(계속 흐르면 4% → 22%).
     * KitKat 은 한 칸만 바뀌어도 창 전체를 다시 그려(Map2dView 1.0.63 참고) 초당 25번으로 묶고 바퀴 수도 묶는다.
     * 다음 프레임은 그릴 때만 예약해 홈이 안 보이면 저절로 멈춘다. 프레임마다 새 객체를 만들지 않는다.
     */
    private static final long MARQ_HOLD_MS = 2200, MARQ_FRAME_MS = 40, MARQ_RESET_MS = 1000;
    private static final int MARQ_LOOPS = 3;
    private static final int MARQ_GO_KMH = 5;     // 이 속도부터 '달림', 0 이면 '정차'. 사이 값은 앞 상태 유지(기어가는 정체에서 되풀이 방지)
    private int marqLoops;
    private boolean marqMoving, marqDone;
    private String marqCut = "", marqCutFor = "";   // "…"으로 자른 이름(이름·칸 폭·글자 크기가 바뀔 때만 다시 만든다)
    private float marqCutW, marqCutSize;
    private String marqName = "";
    private long marqStart, marqDueAt;
    private long marqNext = -1;   // 다음 다시 그리기까지 ms(-1 = 흐를 것 없음)
    private final Paint fadePaint = new Paint();
    private android.graphics.LinearGradient fadeR, fadeL;
    private float fadeKeyX = Float.NaN, fadeKeyW;
    private int fadeKeyC;
    private final Runnable marqTick = new Runnable() {
        @Override public void run() { invalidate(); }
    };
    private final Path arrow = new Path();
    private final Path headPath = new Path();
    private final RectF box = new RectF();

    // 1.0.45/1.0.46 과속단속·안전운행 경고 (왼쪽 현재 속도 바로 아래)
    static final int ALERT_NONE = 0, ALERT_SPEED_CAM = 1, ALERT_SIGNAL_SPEED = 2, ALERT_SCHOOL_CAM = 3,
        ALERT_NON_SPEED_CAM = 4, ALERT_SCHOOL_ZONE = 5, ALERT_SPEED_BUMP = 6, ALERT_SAFETY_OTHER = 7;
    private int alertKind = ALERT_NONE, alertLimit, alertMeters = -1;
    private boolean alertOver;
    private String alertDistText = "", alertSubText = "";
    private final RectF alertBox = new RectF();
    private final Paint signPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint signTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint alertDistPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint alertSubPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path signPath = new Path();
    private final RectF tmpRect = new RectF();
    private final Rect signBounds = new Rect();

    // 1.0.68: 홈 2D 지도 왼쪽 아래 순정 ccNC 축척 버튼(단일 버튼 순환: AUTO -> 50m -> 100m -> AUTO, 0-alloc)
    private static final String TXT_AUTO = "AUTO", TXT_50M = "50m", TXT_100M = "100m", TXT_200M = "200m";
    private boolean scaleVisible;
    private boolean scaleAuto = true;
    private int scaleMeters = 50;
    private boolean scaleTracking, scalePressed;
    private Runnable scaleTapListener;
    private final RectF scaleBox = new RectF();
    private final RectF scaleHit = new RectF();
    private final Paint scaleAutoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint scaleValPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint scaleBarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint.FontMetrics scaleFm = new Paint.FontMetrics();

    // 1.0.135: 홈 2D 지도 오른쪽 아래 아주 작은 (i) — 누르면 4초간 OpenStreetMap 출처(ODbL 출처 표시, 배포용).
    private static final String TXT_OSM = "\u00A9 OpenStreetMap contributors (ODbL)";
    private boolean infoTracking, infoOpen;
    private final RectF infoHit = new RectF();
    private final RectF infoPill = new RectF();
    private final Paint infoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Runnable infoClose = new Runnable() {
        @Override public void run() { if (infoOpen) { infoOpen = false; invalidate(); } }
    };

    // 1.0.46: 5개 테마(none/christmas/capybara/cheesecat/citypop) × 주간/야간 실시간 색상 팔레트
    private String themeSeason = "none";
    private boolean themeDay;
    private int palFrontBg, palBackBg, palStroke, palArrow, palNextArrow, palText, palUnit, palSub;
    private int palAlertBg, palAlertStroke, palAlertText, palAlertSub;
    // 1.0.70: 차선 강조 막대 테마 × 주/야간 팔레트 (바탕·테두리·비활성 칸·경로 칸·추천 강조 칸·강조/경로/비활성 화살표)
    private int palLaneBar, palLaneBorder, palLaneOff, palLaneMid, palLaneHi, palLaneHiInk, palLaneMidInk, palLaneOffInk;
    private static final int ALERT_OVER_BG = 0xECC62828, ALERT_OVER_STROKE = 0x88FFCDD2;
    private static final int SIGN_RED = 0xFFE53935, SIGN_YELLOW = 0xFFF5C33B, SIGN_INK = 0xFF1A1D21;

    MapMotionView(Context context) {
        super(context);
        setClickable(false);
        setFocusable(false);
        setWillNotDraw(false);
        Typeface tfReg = UiFonts.regular(context);
        Typeface tfMed = UiFonts.medium(context);
        speedPaint.setColor(Color.WHITE);
        speedPaint.setTypeface(tfMed);
        speedPaint.setShadowLayer(4f, 0f, 1f, 0xCC000000);
        boxPaint.setStyle(Paint.Style.FILL);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        headPaint.setStyle(Paint.Style.FILL);
        distPaint.setTypeface(tfMed);
        unitPaint.setTypeface(tfReg);
        namePaint.setTypeface(tfReg);
        signTextPaint.setColor(SIGN_INK);
        signTextPaint.setTypeface(tfMed);
        signTextPaint.setTextAlign(Paint.Align.CENTER);
        alertDistPaint.setTypeface(tfMed);
        alertDistPaint.setTextAlign(Paint.Align.CENTER);
        alertSubPaint.setTypeface(tfReg);
        alertSubPaint.setTextAlign(Paint.Align.CENTER);
        scaleAutoPaint.setTypeface(tfMed);
        scaleAutoPaint.setTextAlign(Paint.Align.CENTER);
        scaleValPaint.setTypeface(tfMed);
        scaleValPaint.setTextAlign(Paint.Align.CENTER);
        infoPaint.setTypeface(tfReg);
        scaleBarPaint.setStyle(Paint.Style.STROKE);
        scaleBarPaint.setStrokeCap(Paint.Cap.SQUARE);
        applyPalette();
    }

    /** 1.0.46: 현재 테마(season)와 주간 톤(dayTone)을 반영해 카드·화살표·글자·좌측 단속 필 색상을 맞춘다. */
    void setThemeStyle(String season, boolean dayTone) {
        String s = season == null || season.isEmpty() ? "none" : season;
        boolean d = !"none".equals(s) && !"initiald".equals(s) && dayTone;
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
                setLanePal(0xF0EEF5FC, 0x66967840, 0xFFD8E4F0, 0xFFE8B4B8, 0xFFD9434F, 0xFFFFFFFF, 0xFF5C151D, 0xFF64768C);
            } else {
                setPal(0xFF1A2438, 0xF2111826, 0x5AC6A76C, 0xFFE8CE96, 0xFFE4D6B8, 0xFFF7F3E9, 0xFFE4DCCA, 0xFFAEBCD0,
                    0xD4141D2E, 0x52C6A76C, 0xFFF7F3E9, 0xFFD4C5A2);
                setLanePal(0xF0141D2E, 0x5AC6A76C, 0xFF28344B, 0xFF5D4C2C, 0xFFE8C46A, 0xFF2A1C08, 0xFFFAF0D4, 0xFF8FA0B8);
            }
        } else if ("capybara".equals(themeSeason)) {
            if (themeDay) {
                setPal(0xFFFAF3E8, 0xF5ECE0CE, 0x66B88234, 0xFFA6691E, 0xFF6E4A1E, 0xFF2D1E14, 0xFF4F3826, 0xFF6B533E,
                    0xEBFAF3E8, 0x5CB88234, 0xFF2D1E14, 0xFF6E4A1E);
                setLanePal(0xF0FAF3E8, 0x66B88234, 0xFFE7D9C5, 0xFFF0C990, 0xFFE08E2A, 0xFFFFFFFF, 0xFF4A2B0A, 0xFF7D654E);
            } else {
                setPal(0xFF281D16, 0xF21C1410, 0x5ECFA058, 0xFFF0C46C, 0xFFEAD4A8, 0xFFFAF2E4, 0xFFE8D8C0, 0xFFC8B49B,
                    0xD4211711, 0x55CFA058, 0xFFFAF2E4, 0xFFE0C69A);
                setLanePal(0xF0211711, 0x5ECFA058, 0xFF3A2B21, 0xFF6E4B26, 0xFFF0B45C, 0xFF2C1906, 0xFFFFF0D6, 0xFFA28C78);
            }
        } else if ("cheesecat".equals(themeSeason)) {
            if (themeDay) {
                setPal(0xFFF7F2FC, 0xF5E8DFF4, 0x66B48436, 0xFF9A7024, 0xFF654B22, 0xFF241A38, 0xFF42365C, 0xFF584C72,
                    0xEBF7F2FC, 0x5CB48436, 0xFF241A38, 0xFF654B22);
                setLanePal(0xF0F7F2FC, 0x66B48436, 0xFFE4DCF0, 0xFFF4DF9E, 0xFFE2A824, 0xFF2B1E04, 0xFF4A3608, 0xFF6B5E86);
            } else {
                setPal(0xFF231B3E, 0xF217122A, 0x5ED6B064, 0xFFF5D278, 0xFFEAD8A8, 0xFFFAF4E8, 0xFFE4DCF2, 0xFFC4BAE0,
                    0xD41B1532, 0x55D6B064, 0xFFFAF4E8, 0xFFE5CFA0);
                setLanePal(0xF01B1532, 0x5ED6B064, 0xFF312852, 0xFF6A5834, 0xFFF5D278, 0xFF2C2008, 0xFFFFF4D4, 0xFF968AB8);
            }
        } else if ("citypop".equals(themeSeason)) {
            if (themeDay) {
                setPal(0xFFEEF7FC, 0xF5DAECF8, 0x66248A9E, 0xFF187286, 0xFF2E5C6E, 0xFF162238, 0xFF324860, 0xFF425A74,
                    0xEBEEF7FC, 0x5C248A9E, 0xFF162238, 0xFF187286);
                setLanePal(0xF0EEF7FC, 0x66248A9E, 0xFFD9E6F2, 0xFFF5B8DC, 0xFFE0489E, 0xFFFFFFFF, 0xFF4E1438, 0xFF5D6D86);
            } else {
                setPal(0xFF1D1838, 0xF2131026, 0x5E4BB6C4, 0xFF6AE2EA, 0xFFB8EDF2, 0xFFEEF7FC, 0xFFD0E4F0, 0xFFB5BED8,
                    0xD416122C, 0x554BB6C4, 0xFFEEF7FC, 0xFF96DCE2);
                setLanePal(0xF016122C, 0x5E4BB6C4, 0xFF2B244B, 0xFF682D5C, 0xFFFF6FBF, 0xFF2C0922, 0xFFFFD8EE, 0xFF8E88B0);
            }
        } else if ("initiald".equals(themeSeason)) {
            // 1.0.143: 이니셜D 만화풍은 야간 전용 팔레트
            setPal(0xFF16161B, 0xF20D0D11, 0x88E8E8E4, 0xFFFF364A, 0xFFE8E8E4, 0xFFF6F6F2, 0xFFDCDCD8, 0xFFA8A8B2,
                0xDC121216, 0x80E8E8E4, 0xFFF6F6F2, 0xFFFF5264);
            setLanePal(0xF2121216, 0x80E8E8E4, 0xFF26262E, 0xFF5A1A22, 0xFFE62438, 0xFFFFFFFF, 0xFFFFD8DC, 0xFF8E8E98);
        } else {
            // 기본 ccNC (순정 D-map_guidance 톤: 불투명 깊은 네이비 앞 카드 + 더 어두운 뒤 카드 + 하늘색 화살표)
            setPal(0xFF213042, 0xF2172330, 0x2EFFFFFF, 0xFF35BAEE, 0xFFDCE7F2, 0xFFFFFFFF, 0xFFE2ECF5, 0xFFB8C7D6,
                0xCC16202C, 0x28FFFFFF, 0xFFFFFFFF, 0xFFC5D2DE);
            setLanePal(0xF11A2531, 0x2EFFFFFF, 0xFF354453, 0xFF2C5F66, 0xFF42EAD8, 0xFF07333C, 0xFFD3F5F0, 0xFF8394A3);
        }
    }

    private void setLanePal(int bar, int border, int off, int mid, int hi, int hiInk, int midInk, int offInk) {
        palLaneBar = bar;
        palLaneBorder = border;
        palLaneOff = off;
        palLaneMid = mid;
        palLaneHi = hi;
        palLaneHiInk = hiInk;
        palLaneMidInk = midInk;
        palLaneOffInk = offInk;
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

    /** 순정 아이콘 번호 → 화살표 종류. 모르는 번호·시계 방향 안내(1시·3시·9시 등)는 안내 글자(pn)로 고른다(1.0.131). */
    static int turnKindFor(int ico, String pn) {
        String t = pn == null ? "" : pn.replace(" ", "");
        int fromText = turnKindFromText(t);
        switch (ico) {
            case 0: return (fromText != TURN_NONE && fromText != TURN_OTHER) ? fromText : TURN_STRAIGHT;
            case 35: case 40: case 50: return TURN_STRAIGHT;   // IC / 고가차도·지하차도 진입 / 요금소
            case 1: return TURN_LEFT;
            case 2: return TURN_RIGHT;
            case 3: return TURN_KEEP_LEFT;    // 왼쪽 방향
            case 4: return TURN_KEEP_RIGHT;   // 오른쪽 방향
            case 5: return TURN_UTURN;
            case 103: case 115: return TURN_DEST;
            default: break;
        }
        return fromText != TURN_NONE ? fromText : TURN_OTHER;
    }

    private static int turnKindFromText(String t) {
        if (t == null || t.isEmpty()) return TURN_NONE;
        if (t.indexOf("U턴") >= 0 || t.indexOf("유턴") >= 0) return TURN_UTURN;
        if (t.indexOf("좌회전") >= 0) return TURN_LEFT;
        if (t.indexOf("우회전") >= 0) return TURN_RIGHT;
        if (t.indexOf("11시") >= 0 || t.indexOf("10시") >= 0) return TURN_KEEP_LEFT;
        if (t.indexOf("12시") >= 0) return TURN_STRAIGHT;
        if (t.indexOf("1시") >= 0 || t.indexOf("2시") >= 0) return TURN_KEEP_RIGHT;
        if (t.indexOf("3시") >= 0 || t.indexOf("4시") >= 0 || t.indexOf("5시") >= 0) return TURN_RIGHT;
        if (t.indexOf("7시") >= 0 || t.indexOf("8시") >= 0 || t.indexOf("9시") >= 0) return TURN_LEFT;
        if (t.indexOf("왼쪽") >= 0) return TURN_KEEP_LEFT;
        if (t.indexOf("오른쪽") >= 0) return TURN_KEEP_RIGHT;
        if (t.indexOf("직진") >= 0) return TURN_STRAIGHT;
        if (t.indexOf("목적지") >= 0 || t.indexOf("경유지") >= 0) return TURN_DEST;
        return TURN_OTHER;
    }

    private static String extractFacilityTag(String pn, String tn) {
        String src = (tn != null ? tn : "") + " " + (pn != null ? pn : "");
        if (src.indexOf("하이패스") >= 0) return "하이패스";
        if (src.indexOf("톨게이트") >= 0) return "톨게이트";
        if (src.indexOf("요금소") >= 0) return "요금소";
        if (src.indexOf("지하차도") >= 0) return "지하차도";
        if (src.indexOf("고가차도") >= 0) return "고가차도";
        if (src.indexOf("고가") >= 0) return "고가차도";
        return "";
    }

    /** 방면 이름(dn) → 없으면 교차로·시설 이름(pn) → 시설 종류(tn). 지하차도·고가차도·톨게이트·하이패스 표기 보강(1.0.131). */
    static String turnLabel(String pn, String dn, String tn) {
        String fac = extractFacilityTag(pn, tn);
        String d = dn == null ? "" : dn.trim();
        if (!d.isEmpty()) {
            if (!fac.isEmpty() && d.indexOf(fac) < 0) return d + " · " + fac;
            return d;
        }
        String p = pn == null ? "" : pn.trim();
        if (!p.isEmpty() && !p.matches("(좌회전|우회전|직진|U ?턴|왼쪽 방향|오른쪽 방향)")) {
            if (!fac.isEmpty() && p.indexOf(fac) < 0) return p + " · " + fac;
            return p;
        }
        String t = tn == null ? "" : tn.trim();
        return !t.isEmpty() ? t : fac;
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
        if (kind == ALERT_NONE) {
            alertDistText = "";
            alertSubText = "";
        } else {
            if (m > 0) {
                String[] d = formatDistance(m);
                alertDistText = d[0] + " " + d[1];
            } else if (m == 0 && (kind == ALERT_SCHOOL_ZONE || kind == ALERT_SCHOOL_CAM)) {
                alertDistText = "서행";
            } else {
                alertDistText = "";
            }
            alertSubText = alertShortLabel(kind, lim);
        }
        invalidate();
    }

    boolean hasAlert() {
        return alertKind != ALERT_NONE;
    }

    boolean isOverspeed() {
        return alertKind != ALERT_NONE && alertOver;
    }

    /**
     * 1.0.174(#28): 순정 계기판(ClusterService distToPoint1_I)·순정 내비와 동일하게 10m 단위 내림(floor)으로 맞춘다.
     * 기존 Math.round(m / 10f) * 10 은 405~409m 를 410m 로 올려 정차 중에도 순정(400m)보다 10m 더 남게 보였다.
     */
    static String[] formatDistance(int m) {
        int clamped = Math.max(0, m);
        if (clamped >= 10000) return new String[] { String.valueOf(clamped / 1000), "km" };
        if (clamped >= 1000) return new String[] { String.valueOf((clamped / 100) / 10f).replace(".0", ""), "km" };
        return new String[] { String.valueOf((clamped / 10) * 10), "m" };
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
        updateMarqueeMotion(kmh);
        this.speedText = kmh >= 0 ? String.valueOf(kmh) : "";
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        int hh = getHeight();
        if (getWidth() <= 0 || hh <= 0 || kmh < 0) return;
        float h = sizeUnit(getWidth(), hh);
        String text = speedText;
        // 1.0.142: 속도 숫자(높이 0.100h, top=0.108h)를 좌측 컬럼 공통 중심(cx=0.167h, 0.034h..0.300h)에 정확히 정렬
        speedPaint.setTextSize(100f);
        speedPaint.getTextBounds("0", 0, 1, digits);
        float digitHeight = Math.max(1, digits.height());
        speedPaint.setTextSize(100f * (h * 0.100f) / digitHeight);
        speedPaint.getTextBounds(text, 0, text.length(), digits);
        float colLeft = leftColumnLeft(h);
        float cx = leftColumnCenterX(h);
        float left = Math.max(colLeft, cx - digits.width() / 2f);
        float top = h * 0.108f;
        // 1.0.85: 홈 지도 속도 숫자 뒤 배경 사각형 제거 — 순정 ccNC처럼 글자+그림자만 깔끔하게 표시.
        canvas.drawText(text, left - digits.left, top - digits.top, speedPaint);
    }

    /** 1.0.68: 왼쪽 아래 2D 지도 축척 버튼 탭 콜백. */
    void setScaleTapListener(Runnable listener) {
        scaleTapListener = listener;
    }

    /** 1.0.68: 홈 2D 지도 축척 버튼 표시 여부·모드(AUTO)·현재 축척(50/100/200 m). */
    void setScaleControl(boolean visible, boolean auto, int meters) {
        int m = meters <= 50 ? 50 : meters <= 100 ? 100 : 200;
        if (visible == scaleVisible && auto == scaleAuto && m == scaleMeters) return;
        scaleVisible = visible;
        scaleAuto = auto;
        scaleMeters = m;
        if (!visible) {
            scaleTracking = false;
            scalePressed = false;
            scaleBox.setEmpty();
            scaleHit.setEmpty();
        }
        invalidate();
    }

    /**
     * 1.0.188: 지도 위 어디에서 좌우 스와이프를 시작해도 축척/(i) 영역이 터치를 가로채지 않도록
     * onTouchEvent는 항상 false를 반환해 WebView로 100% 통과시키고,
     * 짧은 탭(<16px)만 HomeActivity.dispatchTouchEvent -> handlePassiveTap()으로 처리한다.
     */
    @Override public boolean onTouchEvent(MotionEvent event) {
        return false;
    }

    boolean handlePassiveTap(float viewX, float viewY) {
        if (getVisibility() != VISIBLE || getAlpha() < 0.5f) return false;
        android.view.ViewParent parent = getParent();
        if (parent instanceof View && (((View) parent).getVisibility() != VISIBLE || ((View) parent).getAlpha() < 0.5f)) {
            return false;
        }
        if (scaleVisible && !infoHit.isEmpty() && infoHit.contains(viewX, viewY)) {
            removeCallbacks(infoClose);
            infoOpen = !infoOpen;
            if (infoOpen) postDelayed(infoClose, 4000);
            invalidate();
            return true;
        }
        if (scaleVisible && !scaleHit.isEmpty() && scaleHit.contains(viewX, viewY)) {
            if (scaleTapListener != null) scaleTapListener.run();
            invalidate();
            return true;
        }
        return false;
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        drawAlert(canvas);
        marqNext = -1;
        drawTurn(canvas);
        if (laneKinds != null) drawLanes(canvas, getWidth(), getHeight());
        if (scaleVisible) {
            drawScale(canvas, getWidth(), getHeight());
            drawInfo(canvas, getWidth(), getHeight());
        }
        removeCallbacks(marqTick);
        if (marqNext >= 0) postOnAnimationDelayed(marqTick, marqNext);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(marqTick);
        removeCallbacks(expireLanes);
        removeCallbacks(infoClose);
        super.onDetachedFromWindow();
    }

    /** 1.0.131: 흐르는 이름의 지금 밀린 거리(0 = 처음 자리). 한 바퀴 = 이름 폭 + 사이 간격, 끝나면 처음 자리로 돌아와 다시 멈춤. */
    private float marqueeOffset(float loop, float speed) {
        long now = android.os.SystemClock.uptimeMillis();
        if (!turnName.equals(marqName)) {
            marqName = turnName;   // 새 이름 → 처음부터 MARQ_LOOPS 바퀴
            marqStart = now;
            marqLoops = 0;
            marqDone = false;
        } else if (marqDone) {
            marqNext = -1;   // 서 있는 동안 다 흘렀으면 멈춤(다시 달리거나 이름이 바뀔 때까지 다시 그리기 없음)
            return 0f;
        } else if (now - marqDueAt > MARQ_RESET_MS) {
            marqStart = now;   // 예약보다 1초 넘게 늦음 = 홈이 가려졌다 돌아옴 → 이번 바퀴를 처음부터
        }
        long t = now - marqStart;
        float off = 0f;
        if (t < MARQ_HOLD_MS) {
            marqNext = MARQ_HOLD_MS - t;
        } else {
            off = (t - MARQ_HOLD_MS) * speed / 1000f;
            if (off >= loop) {
                off = 0f;
                marqStart = now;
                if (!marqMoving && ++marqLoops >= MARQ_LOOPS) {
                    marqDone = true;
                    marqNext = -1;
                    return 0f;
                }
                marqNext = MARQ_HOLD_MS;
            } else {
                marqNext = MARQ_FRAME_MS;
            }
        }
        marqDueAt = now + marqNext;
        return off;
    }

    /** 1.0.196: 달림/정차가 바뀌면 바퀴 수를 새로 센다. 멈춰 있던 이름은 처음 자리부터 다시 흐른다. */
    private void updateMarqueeMotion(int kmh) {
        boolean moving = kmh >= MARQ_GO_KMH || marqMoving && kmh > 0;
        if (moving == marqMoving) return;
        marqMoving = moving;
        marqLoops = 0;
        if (marqDone) {
            marqDone = false;
            marqStart = android.os.SystemClock.uptimeMillis();
            marqDueAt = marqStart;
        }
    }

    private String cutName(String name, float avail) {
        float size = namePaint.getTextSize();
        if (!name.equals(marqCutFor) || avail != marqCutW || size != marqCutSize) {
            marqCut = android.text.TextUtils.ellipsize(name, new android.text.TextPaint(namePaint), avail,
                android.text.TextUtils.TruncateAt.END).toString();
            marqCutFor = name;
            marqCutW = avail;
            marqCutSize = size;
        }
        return marqCut;
    }

    /** 1.0.131: 흐르는 이름 칸 양 끝을 카드 바탕색으로 흐리게(그라데이션은 자리·색이 바뀔 때만 새로 만든다). */
    private void drawNameFade(Canvas canvas, float x0, float w, float top, float bottom, float fw, boolean left) {
        if (fadeR == null || x0 != fadeKeyX || w != fadeKeyW || palFrontBg != fadeKeyC) {
            int solid = palFrontBg, clear = palFrontBg & 0x00FFFFFF;
            fadeR = new android.graphics.LinearGradient(x0 + w - fw, 0, x0 + w, 0, clear, solid,
                android.graphics.Shader.TileMode.CLAMP);
            fadeL = new android.graphics.LinearGradient(x0, 0, x0 + fw, 0, solid, clear,
                android.graphics.Shader.TileMode.CLAMP);
            fadeKeyX = x0;
            fadeKeyW = w;
            fadeKeyC = palFrontBg;
        }
        fadePaint.setShader(fadeR);
        canvas.drawRect(x0 + w - fw, top, x0 + w, bottom, fadePaint);
        if (left) {
            fadePaint.setShader(fadeL);
            canvas.drawRect(x0, top, x0 + fw, bottom, fadePaint);
        }
    }

    /** 1.0.135: (i) 누르면 출처 4초 표시, 다시 누르면 닫음. 축척 버튼과 같은 조건(우리 2D 지도일 때만). */
    private boolean infoTouch(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            infoTracking = scaleVisible && !infoHit.isEmpty() && getVisibility() == VISIBLE && getAlpha() >= 0.5f
                && infoHit.contains(event.getX(), event.getY());
            return infoTracking;
        }
        if (!infoTracking) return false;
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            infoTracking = false;
            if (action == MotionEvent.ACTION_UP && infoHit.contains(event.getX(), event.getY())) {
                removeCallbacks(infoClose);
                infoOpen = !infoOpen;
                if (infoOpen) postDelayed(infoClose, 4000);
                invalidate();
            }
        }
        return true;
    }

    private void drawInfo(Canvas canvas, int w, int hh) {
        if (w <= 0 || hh <= 0) return;
        float h = sizeUnit(w, hh);
        float r = h * 0.017f, margin = h * 0.016f;   // 아주 작게: 지름 약 3.4% 높이
        // 1.0.190: 순정 ccNC 처럼 축척 버튼이 오른쪽 아래로 이동함에 따라 (i) 출처 버튼은 왼쪽 아래로 배치해 겹침 방지
        float cx = margin + r, cy = hh - margin - r;
        float pad = h * 0.03f;   // 누르는 자리는 그림보다 넉넉히
        infoHit.set(0f, cy - r - pad, cx + r + pad, hh);
        boolean isDefault = "none".equals(themeSeason);
        boolean lightTone = isDefault ? dark : themeDay;
        int ink = isDefault ? (lightTone ? 0xFF16202C : 0xFFFFFFFF) : palText;
        int bg = isDefault ? (lightTone ? 0xFFF4F8FC : 0xFF16202C) : palFrontBg;
        infoPaint.setStyle(Paint.Style.FILL);
        if (infoOpen) {
            infoPaint.setTextSize(h * 0.034f);
            infoPaint.setTextAlign(Paint.Align.LEFT);
            float tw = infoPaint.measureText(TXT_OSM), ph = h * 0.058f;
            infoPill.set(cx - r, cy - ph / 2f, cx + r + h * 0.02f + tw + h * 0.024f, cy + ph / 2f);
            infoPaint.setColor((bg & 0x00FFFFFF) | 0xE0000000);
            canvas.drawRoundRect(infoPill, ph / 2f, ph / 2f, infoPaint);
            infoPaint.setColor(ink);
            infoPaint.getFontMetrics(scaleFm);
            canvas.drawText(TXT_OSM, cx + r + h * 0.02f, cy - (scaleFm.ascent + scaleFm.descent) / 2f, infoPaint);
        }
        infoPaint.setColor((bg & 0x00FFFFFF) | 0x8C000000);
        canvas.drawCircle(cx, cy, r, infoPaint);
        infoPaint.setColor((ink & 0x00FFFFFF) | 0xB3000000);
        infoPaint.setTextSize(r * 1.45f);
        infoPaint.setTextAlign(Paint.Align.CENTER);
        infoPaint.setFakeBoldText(true);
        infoPaint.getFontMetrics(scaleFm);
        canvas.drawText("i", cx, cy - (scaleFm.ascent + scaleFm.descent) / 2f, infoPaint);
        infoPaint.setFakeBoldText(false);
    }

    /**
     * 1.0.68/1.0.190: 홈 2D 지도 오른쪽 아래 순정 ccNC 축척 버튼(단일 버튼 순환: AUTO -> 50m -> 100m -> AUTO).
     * 순정 ccNC 홈 지도(ccNC_D-systemoverview_home_main.png)와 동일하게 오른쪽 아래에 배치하고 6개 테마 × 주/야간 색상을 따른다.
     */
    private void drawScale(Canvas canvas, int w, int hh) {
        if (w <= 0 || hh <= 0) return;
        float h = sizeUnit(w, hh);   // 1.0.126: 크기만 줄이고 자리는 실제 지도 칸 아래 기준
        float marginB = h * 0.035f;
        float marginR = h * EDGE_MARGIN_RATIO;
        float btnH = h * 0.130f, btnW = leftColumnWidth(h), radius = h * 0.028f;
        float left = Math.max(marginR, w - marginR - btnW), top = hh - marginB - btnH;
        scaleBox.set(left, top, left + btnW, top + btnH);
        float hitPad = h * 0.022f;
        scaleHit.set(Math.max(0f, scaleBox.left - hitPad), Math.max(0f, scaleBox.top - hitPad),
            Math.min(w, scaleBox.right + hitPad), Math.min(hh, scaleBox.bottom + hitPad));

        boolean isDefault = "none".equals(themeSeason);
        boolean lightTone = isDefault ? dark : themeDay;
        int bg, border, accent, ink, barC;
        if (isDefault) {
            if (lightTone) {
                bg = 0xEBF4F8FC;
                accent = 0xFF167DB5;
                ink = 0xFF16202C;
                barC = 0xFF566B80;
                border = scaleAuto ? 0x99167DB5 : 0x3D1A2838;
            } else {
                bg = 0xE216202C;
                accent = 0xFF35BAEE;
                ink = 0xFFFFFFFF;
                barC = 0xFFB8C7D6;
                border = scaleAuto ? 0x9935BAEE : 0x38FFFFFF;
            }
        } else {
            bg = (palFrontBg & 0x00FFFFFF) | 0xEB000000;
            accent = palArrow;
            ink = palText;
            barC = palSub;
            border = scaleAuto ? ((palArrow & 0x00FFFFFF) | 0x99000000) : palStroke;
        }

        boxPaint.setStyle(Paint.Style.FILL);
        boxPaint.setColor(bg);
        canvas.drawRoundRect(scaleBox, radius, radius, boxPaint);
        if (scalePressed) {
            boxPaint.setColor(lightTone ? 0x1A000000 : 0x28FFFFFF);
            canvas.drawRoundRect(scaleBox, radius, radius, boxPaint);
        }
        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(Math.max(1.2f, h * (scaleAuto ? 0.0040f : 0.0030f)));
        boxPaint.setColor(border);
        canvas.drawRoundRect(scaleBox, radius, radius, boxPaint);
        boxPaint.setStyle(Paint.Style.FILL);

        float cx = scaleBox.centerX();
        float barW = btnW * 0.62f, barY = scaleBox.bottom - btnH * 0.14f, tickH = btnH * 0.11f;
        float bx1 = cx - barW * 0.5f, bx2 = cx + barW * 0.5f;
        scaleBarPaint.setColor(scaleAuto ? ((accent & 0x00FFFFFF) | 0xCC000000) : barC);
        scaleBarPaint.setStrokeWidth(Math.max(1.5f, h * 0.0040f));
        canvas.drawLine(bx1, barY, bx2, barY, scaleBarPaint);
        canvas.drawLine(bx1, barY - tickH, bx1, barY, scaleBarPaint);
        canvas.drawLine(bx2, barY - tickH, bx2, barY, scaleBarPaint);

        String label = scaleMeters <= 50 ? TXT_50M : scaleMeters <= 100 ? TXT_100M : TXT_200M;
        if (scaleAuto) {
            scaleAutoPaint.setTextSize(btnH * 0.21f);
            scaleAutoPaint.setColor(accent);
            scaleAutoPaint.getFontMetrics(scaleFm);
            float autoBase = scaleBox.top + btnH * 0.28f - (scaleFm.ascent + scaleFm.descent) * 0.5f;
            canvas.drawText(TXT_AUTO, cx, autoBase, scaleAutoPaint);

            scaleValPaint.setTextSize(btnH * 0.34f);
            scaleValPaint.setColor(ink);
            scaleValPaint.getFontMetrics(scaleFm);
            float valBase = scaleBox.top + btnH * 0.61f - (scaleFm.ascent + scaleFm.descent) * 0.5f;
            canvas.drawText(label, cx, valBase, scaleValPaint);
        } else {
            scaleValPaint.setTextSize(btnH * 0.42f);
            scaleValPaint.setColor(ink);
            scaleValPaint.getFontMetrics(scaleFm);
            float valBase = scaleBox.top + btnH * 0.45f - (scaleFm.ascent + scaleFm.descent) * 0.5f;
            canvas.drawText(label, cx, valBase, scaleValPaint);
        }
    }

    /**
     * 1.0.46: 실제 ccNC 홈 지도 카드와 같은 오른쪽 위 계단형 회전 카드.
     * - 뒤 카드(그다음 회전): 앞 카드와 오른쪽 끝을 맞추고 왼쪽만 안으로 들여쓰기 + 앞보다 어두운 배경.
     * - 앞 카드(현재 회전): 5개 테마 × 주/야간 팔레트 연동.
     */
    /**
     * 1.0.126: 지도 위 표시(속도·경보·회전 카드·차선 막대·축척 버튼) 크기 기준. 크기는 지도 칸 높이 비율로 정해 K8 지도 칸(가로/세로 약 2.48)에 맞춰 왔다.
     * 8인치(16:9)는 지도 칸 높이는 K8 과 같고 가로만 좁아(약 1.98) 표시가 상대적으로 커 보였다 → 화면이 16:9 쪽일 때만
     * 지도 칸 비율만큼 줄인다(최소 0.72). K8(8:3) 화면은 지도·미디어 확대 설정과 상관없이 그대로(1).
     */
    private float sizeUnit(int w, int h) {
        return h * aspectScale(getResources(), w, h);
    }

    /** 1.0.126: 16:9 화면에서 지도 칸이 K8(가로/세로 약 2.48)보다 좁은 만큼 지도 안 표시를 줄이는 배수(0.72~1). Map2dView 도 같이 쓴다. */
    static float aspectScale(android.content.res.Resources res, int w, int h) {
        android.util.DisplayMetrics dm = res.getDisplayMetrics();
        int sw = Math.max(dm.widthPixels, dm.heightPixels), sh = Math.min(dm.widthPixels, dm.heightPixels);
        if (w <= 0 || h <= 0 || sh <= 0 || sw / (float) sh >= 2.2f) return 1f;
        return Math.max(0.72f, Math.min(1f, (w / (float) h) / 2.48f));
    }

    private void drawTurn(Canvas canvas) {
        int w = getWidth(), hh = getHeight();
        if (w <= 0 || hh <= 0 || turnKind == TURN_NONE) return;
        float h = sizeUnit(w, hh);
        float marginR = h * EDGE_MARGIN_RATIO, topMargin = h * 0.070f, peek = h * 0.140f;
        String[] dist = formatDistance(turnMeters);
        distPaint.setColor(palText);
        unitPaint.setColor(palUnit);
        namePaint.setColor(palSub);
        distPaint.setTextSize(h * 0.125f);
        unitPaint.setTextSize(h * 0.068f);
        namePaint.setTextSize(h * 0.054f);

        float padX = h * 0.044f, padY = h * 0.034f, icon = h * 0.150f, iconGap = h * 0.036f;
        float unitGap = h * 0.012f;
        // 1.0.67: 카드 크기 고정(사용자: 이름 길이·유무에 따라 판 크기가 들쑥날쑥). 긴 이름은 "…"으로 자르고,
        // 아주 긴 거리 글자(드묾)는 글자 크기를 줄여 맞춘다.
        // 1.0.124: 8인치(16:9)처럼 지도 칸이 덜 납작하면 카드 왼쪽 끝이 가운데 내 차(가로 0.5w, 반폭 약 37px)까지 와서
        // 차를 가렸다(이슈 #14 사진). 카드는 차 오른쪽에서 끝나게 줄인다(너무 좁아지면 0.55h 에서 멈춤, 글자는 dk 로 맞춤).
        // 1.0.131: 사용자 "순정 회전 지시 비율 좀 줄여 줘. 너무 좌우로 널려." → 폭 0.80h(가로:세로 약 2.7:1)는
        // 화살표·거리 뒤 오른쪽이 텅 비어 옆으로 퍼져 보였다. 가장 긴 거리("2.6 km")·이름 한 줄이 들어가는
        // 0.62h(약 2.1:1)로 줄이고, 최소 폭도 0.55h → 0.50h. 크기 고정(1.0.67)은 그대로, 뒤 카드는 앞 카드 폭을 따라간다.
        float carHalf = 40f * Math.max(480, getResources().getDisplayMetrics().heightPixels) / 720f;
        float beside = w * 0.5f - carHalf - h * 0.03f - marginR;
        float boxW = Math.max(h * 0.50f, Math.min(Math.min(h * 0.62f, w * 0.48f), beside));
        float boxH = h * 0.295f;
        float maxText = boxW - padX * 2.15f - icon - iconGap;
        float distW = distPaint.measureText(dist[0]) + unitGap + unitPaint.measureText(dist[1]);
        float dk = distW > maxText && distW > 0 ? maxText / distW : 1f;
        distPaint.setTextSize(h * 0.125f * dk);
        unitPaint.setTextSize(h * 0.068f * dk);
        // 1.0.131: "…" 자르기(그릴 때마다 TextPaint·문자열을 새로 만듦) 대신 길면 흐르게(아래 marqueeOffset).
        String name = turnName;
        float nameW = name.isEmpty() ? 0f : namePaint.measureText(name);
        boolean next = nextKind != TURN_NONE;
        float top = topMargin + (next ? peek : 0f);
        box.set(w - marginR - boxW, top, w - marginR, top + boxH);
        float r = h * 0.048f;

        if (next) {
            drawNext(canvas, box, topMargin, peek, r, h);
            distPaint.setColor(palText);
            unitPaint.setColor(palUnit);
            distPaint.setTextSize(h * 0.125f * dk);
            unitPaint.setTextSize(h * 0.068f * dk);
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
            float nameBase = box.bottom - padY - nm.descent;
            // 이름 칸은 거리 글자와 같은 폭(maxText)에 아이콘 쪽 여백 없이 오른쪽 안쪽 여백까지 조금 더 쓴다.
            float avail = box.right - padX * 0.9f - tx;
            if (nameW <= avail + 0.5f) {
                canvas.drawText(name, tx, nameBase, namePaint);
            } else {
                float gap = h * 0.12f, loop = nameW + gap;
                float off = marqueeOffset(loop, h * 0.15f);   // K8 약 55px/초
                if (marqDone) {
                    canvas.drawText(cutName(name, avail), tx, nameBase, namePaint);
                    return;
                }
                float ny0 = nameBase + nm.ascent - h * 0.01f, ny1 = nameBase + nm.descent + h * 0.01f;
                canvas.save();
                canvas.clipRect(tx, ny0, tx + avail, ny1);
                canvas.drawText(name, tx - off, nameBase, namePaint);
                if (loop - off < avail) canvas.drawText(name, tx - off + loop, nameBase, namePaint);
                drawNameFade(canvas, tx, avail, ny0, ny1, h * 0.04f, off > 0f);
                canvas.restore();
            }
        }
    }

    // 1.0.65/1.0.70: 순정 내비처럼 지도 아래 가운데 차선 막대.
    // 1.0.70: 5개 테마 × 주/야간 강조 색상 연동 + 복합 차선(직진+우회전, 직진+좌회전, 유턴+좌회전 등) 공유 기둥 분기 화살표로 겹침 제거.
    private void drawLanes(Canvas canvas, int w, int hh) {
        int n = laneKinds.length;
        if (w <= 0 || hh <= 0 || n == 0) return;
        float h = sizeUnit(w, hh);   // 1.0.126: 크기만 줄이고 자리는 실제 지도 칸 아래 기준
        float height = h * 0.13f, gap = h * 0.009f, radius = h * 0.024f;
        float cell = Math.min(h * 0.11f, (w * 0.8f - gap) / n);
        float total = gap + cell * n;
        float left = (w - total) / 2f, top = hh - h * 0.035f - height;

        boolean defaultDay = "none".equals(themeSeason) && dark;
        int barBg = defaultDay ? 0xECF0F5FA : palLaneBar;
        int barStroke = defaultDay ? 0x3D1A2838 : palLaneBorder;
        int offBg = defaultDay ? 0xFFDCE5EE : palLaneOff;
        int midBg = defaultDay ? 0xFF9AD9DE : palLaneMid;
        int hiBg = defaultDay ? 0xFF1898AA : palLaneHi;
        int hiInk = defaultDay ? 0xFFFFFFFF : palLaneHiInk;
        int midInk = defaultDay ? 0xFF0B3A42 : palLaneMidInk;
        int offInk = defaultDay ? 0xFF607488 : palLaneOffInk;
        int hiDim = (hiInk & 0x00FFFFFF) | 0x70000000;
        int midDim = (midInk & 0x00FFFFFF) | 0x70000000;

        row.set(left, top, left + total, top + height);
        boxPaint.setStyle(Paint.Style.FILL);
        boxPaint.setColor(barBg);
        canvas.drawRoundRect(row, radius, radius, boxPaint);
        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(Math.max(1f, h * 0.0030f));
        boxPaint.setColor(barStroke);
        canvas.drawRoundRect(row, radius, radius, boxPaint);
        boxPaint.setStyle(Paint.Style.FILL);

        boolean anyRec = false;
        for (int[] v : laneValid) for (int x : v) if (x == 2) anyRec = true;
        int want = anyRec ? 2 : 1;
        float size = Math.min(height * 0.76f, cell * 0.90f);
        for (int i = 0; i < n; i++) {
            int[] kinds = laneKinds[i], valid = laneValid[i];
            boolean hi = false, mid = false;
            for (int x : valid) {
                if (x == want) hi = true;
                else if (anyRec && x == 1) mid = true;
            }
            float x = left + gap + cell * i;
            row.set(x, top + gap, x + cell - gap, top + height - gap);
            boxPaint.setColor(hi ? hiBg : mid ? midBg : offBg);
            canvas.drawRoundRect(row, radius * 0.7f, radius * 0.7f, boxPaint);
            float ax = row.centerX() - size / 2f, ay = row.centerY() - size / 2f;
            if (kinds.length == 0) {
                linePaint.setColor(offInk);
                linePaint.setStrokeWidth(h * 0.009f);
                canvas.drawLine(row.centerX(), row.centerY() - size * 0.26f, row.centerX(), row.centerY() + size * 0.26f, linePaint);
                continue;
            }
            if (kinds.length == 1) {
                boolean strong = hi ? valid[0] == want : mid && valid[0] == 1;
                int c = hi ? (strong ? hiInk : hiDim) : mid ? (strong ? midInk : midDim) : offInk;
                linePaint.setColor(c);
                headPaint.setColor(c);
                drawArrow(canvas, kinds[0], ax, ay, size);
                continue;
            }
            // 복합 차선(2개 이상 방향): 공유 세로 기둥에서 갈라지게 그려 좌·우 어느 쪽도 겹치지 않는다.
            boolean hasL = false, hasR = false, hasU = false, hasS = false;
            for (int k = 0; k < kinds.length; k++) {
                int kd = kinds[k];
                if (kd == TURN_LEFT || kd == TURN_KEEP_LEFT) hasL = true;
                else if (kd == TURN_RIGHT || kd == TURN_KEEP_RIGHT) hasR = true;
                else if (kd == TURN_UTURN) hasU = true;
                else if (kd == TURN_STRAIGHT) hasS = true;
            }
            float tx = ((hasL || hasU) && hasR) ? 0.50f : hasR ? 0.32f : (hasL || hasU) ? 0.68f : 0.50f;
            // 흐린 방향 먼저, 강조 방향은 마지막에(같은 공유 기둥 위로 선명하게 덮어 그림)
            for (int pass = 0; pass < 2; pass++) {
                for (int k = 0; k < kinds.length; k++) {
                    boolean strong = hi ? valid[k] == want : mid && valid[k] == 1;
                    if ((pass == 1) != strong) continue;
                    int c = hi ? (strong ? hiInk : hiDim) : mid ? (strong ? midInk : midDim) : offInk;
                    linePaint.setColor(c);
                    headPaint.setColor(c);
                    drawLaneBranch(canvas, kinds[k], ax, ay, size, tx, hasU, hasS);
                }
            }
        }
    }

    /** 1.0.70: 복합 차선 전용 분기 화살표. 공유 세로 기둥(tx)에서 각 방향이 교차 없이 갈라진다. */
    private void drawLaneBranch(Canvas c, int kind, float x, float y, float s, float tx, boolean hasU, boolean hasS) {
        linePaint.setStrokeWidth(s * 0.105f);
        arrow.reset();
        switch (kind) {
            case TURN_STRAIGHT:
                line(c, x, y, s, tx, 0.90f, tx, 0.30f);
                headSized(c, x, y, s, tx, 0.08f, -90f, 0.25f, 0.165f);
                break;
            case TURN_RIGHT:
                arrow.moveTo(x + s * tx, y + s * 0.90f);
                arrow.lineTo(x + s * tx, y + s * 0.62f);
                arrow.quadTo(x + s * tx, y + s * 0.52f, x + s * (tx + 0.10f), y + s * 0.52f);
                arrow.lineTo(x + s * 0.76f, y + s * 0.52f);
                c.drawPath(arrow, linePaint);
                headSized(c, x, y, s, 0.94f, 0.52f, 0f, 0.25f, 0.165f);
                break;
            case TURN_LEFT: {
                float armY = hasU ? (hasS ? 0.34f : 0.26f) : 0.52f;
                arrow.moveTo(x + s * tx, y + s * 0.90f);
                arrow.lineTo(x + s * tx, y + s * (armY + 0.10f));
                arrow.quadTo(x + s * tx, y + s * armY, x + s * (tx - 0.10f), y + s * armY);
                arrow.lineTo(x + s * 0.24f, y + s * armY);
                c.drawPath(arrow, linePaint);
                headSized(c, x, y, s, 0.06f, armY, 180f, 0.25f, 0.165f);
                break;
            }
            case TURN_KEEP_RIGHT:
                arrow.moveTo(x + s * tx, y + s * 0.90f);
                arrow.lineTo(x + s * tx, y + s * 0.66f);
                arrow.lineTo(x + s * 0.74f, y + s * 0.38f);
                c.drawPath(arrow, linePaint);
                headSized(c, x, y, s, 0.90f, 0.22f, -45f, 0.25f, 0.165f);
                break;
            case TURN_KEEP_LEFT:
                arrow.moveTo(x + s * tx, y + s * 0.90f);
                arrow.lineTo(x + s * tx, y + s * 0.66f);
                arrow.lineTo(x + s * 0.26f, y + s * 0.38f);
                c.drawPath(arrow, linePaint);
                headSized(c, x, y, s, 0.10f, 0.22f, -135f, 0.25f, 0.165f);
                break;
            case TURN_UTURN: {
                float uLeft = Math.max(0.18f, tx - 0.38f);
                float archY = hasS ? 0.68f : 0.62f;
                float ctrlY = hasS ? 0.52f : 0.44f;
                arrow.moveTo(x + s * tx, y + s * 0.90f);
                arrow.lineTo(x + s * tx, y + s * archY);
                arrow.cubicTo(x + s * tx, y + s * ctrlY, x + s * uLeft, y + s * ctrlY, x + s * uLeft, y + s * archY);
                arrow.lineTo(x + s * uLeft, y + s * 0.72f);
                c.drawPath(arrow, linePaint);
                headSized(c, x, y, s, uLeft, 0.92f, 90f, 0.23f, 0.155f);
                break;
            }
            default:
                drawArrow(c, kind, x, y, s);
                break;
        }
    }

    /**
     * 그다음 회전 = 실제 ccNC 처럼 앞 카드와 오른쪽 끝을 맞추고 왼쪽만 들여쓴 뒤 카드(앞보다 어두운 톤).
     */
    private void drawNext(Canvas canvas, RectF front, float top, float peek, float r, float h) {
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
        int w = getWidth(), hh = getHeight();
        if (w <= 0 || hh <= 0 || alertKind == ALERT_NONE) return;
        float h = sizeUnit(w, hh);
        float sign = h * 0.210f, padX = h * 0.028f, padY = h * 0.024f;
        float distGap = h * 0.020f, subGap = h * 0.010f;

        String distText = alertDistText;
        String subText = alertSubText;

        float colLeft = leftColumnLeft(h);
        float colW = leftColumnWidth(h);
        float colRight = leftColumnRight(h);
        float cx = leftColumnCenterX(h);
        float maxTextW = colW - padX * 1.4f;

        alertDistPaint.setTextSize(h * 0.056f);
        alertSubPaint.setTextSize(h * 0.040f);
        if (!distText.isEmpty()) {
            float dw = alertDistPaint.measureText(distText);
            if (dw > maxTextW && dw > 0f) alertDistPaint.setTextSize(h * 0.056f * (maxTextW / dw));
        }
        if (!subText.isEmpty()) {
            float sw = alertSubPaint.measureText(subText);
            if (sw > maxTextW && sw > 0f) alertSubPaint.setTextSize(h * 0.040f * (maxTextW / sw));
        }
        boolean school = alertKind == ALERT_SCHOOL_CAM || alertKind == ALERT_SCHOOL_ZONE;
        alertDistPaint.setColor(alertOver ? Color.WHITE : palAlertText);
        alertSubPaint.setColor(alertOver ? 0xFFFFEBEE : (school && !themeDay ? 0xFFFFE082 : palAlertSub));

        Paint.FontMetrics dm = alertDistPaint.getFontMetrics();
        Paint.FontMetrics sm = alertSubPaint.getFontMetrics();
        float distH = distText.isEmpty() ? 0f : (dm.descent - dm.ascent);
        float subH = subText.isEmpty() ? 0f : (sm.descent - sm.ascent);

        float pillH = padY + sign + (distH > 0f ? distGap + distH : 0f) + (subH > 0f ? subGap + subH : 0f) + padY;
        float pillTop = kmh >= 0 ? h * 0.246f : h * 0.070f;
        if (pillTop + pillH > hh - h * 0.03f) pillTop = Math.max(h * 0.04f, hh - h * 0.03f - pillH);
        alertBox.set(colLeft, pillTop, colRight, pillTop + pillH);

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
                float px = x + s - pw * 0.88f, py = y - s * 0.02f;
                signPaint.setStyle(Paint.Style.FILL);
                signPaint.setColor(0xFF181C20);
                tmpRect.set(px, py, px + pw, py + ph);
                c.drawRoundRect(tmpRect, pw * 0.45f, pw * 0.45f, signPaint);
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
            tmpRect.set(cx - s * 0.22f, cy - s * 0.11f, cx + s * 0.22f, cy + s * 0.16f);
            c.drawRoundRect(tmpRect, s * 0.05f, s * 0.05f, signPaint);
            tmpRect.set(cx - s * 0.09f, cy - s * 0.18f, cx + s * 0.09f, cy - s * 0.08f);
            c.drawRoundRect(tmpRect, s * 0.03f, s * 0.03f, signPaint);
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
            tmpRect.set(cx - s * 0.20f, y + s * 0.56f, cx + s * 0.20f, y + s * 0.96f);
            c.drawArc(tmpRect, 180f, 180f, true, signPaint);
        } else if (alertKind == ALERT_SCHOOL_ZONE) {
            c.drawCircle(cx - s * 0.08f, y + s * 0.44f, s * 0.065f, signPaint);
            tmpRect.set(cx - s * 0.14f, y + s * 0.53f, cx - s * 0.02f, y + s * 0.79f);
            c.drawRoundRect(tmpRect, s * 0.03f, s * 0.03f, signPaint);
            c.drawCircle(cx + s * 0.10f, y + s * 0.51f, s * 0.055f, signPaint);
            tmpRect.set(cx + s * 0.05f, y + s * 0.59f, cx + s * 0.15f, y + s * 0.79f);
            c.drawRoundRect(tmpRect, s * 0.03f, s * 0.03f, signPaint);
        } else {
            tmpRect.set(cx - s * 0.045f, y + s * 0.34f, cx + s * 0.045f, y + s * 0.64f);
            c.drawRoundRect(tmpRect, s * 0.03f, s * 0.03f, signPaint);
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
        headSized(c, x, y, s, tx, ty, deg, 0.34f, 0.22f);
    }

    private void headSized(Canvas c, float x, float y, float s, float tx, float ty, float deg, float lenRatio, float halfRatio) {
        double a = Math.toRadians(deg);
        float len = s * lenRatio, half = s * halfRatio;
        float px = x + s * tx, py = y + s * ty;
        float bx = px - (float) Math.cos(a) * len, by = py - (float) Math.sin(a) * len;
        float nx = (float) -Math.sin(a) * half, ny = (float) Math.cos(a) * half;
        headPath.reset();
        headPath.moveTo(px, py);
        headPath.lineTo(bx + nx, by + ny);
        headPath.lineTo(bx - nx, by - ny);
        headPath.close();
        c.drawPath(headPath, headPaint);
    }
}
