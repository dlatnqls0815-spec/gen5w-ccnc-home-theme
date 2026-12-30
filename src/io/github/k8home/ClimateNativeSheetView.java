package io.github.k8home;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * 1.0.191: 순수 Android 네이티브 60fps 시트·공조 팝업 뷰.
 * 기존 별도 WebView(생성 1.1초 / 상주 시 두 번째 GL 컨텍스트로 홈 스와이프 4배 악화)를 대체해
 * 5~15ms 즉각 오픈, 60fps translationY 애니메이션·드래그 닫기, 평소 ViewRootImpl 1개 유지를 달성한다.
 * 차량 제어 경로는 기존 ClimateController.dispatch(action, value) 그대로 사용한다.
 */
final class ClimateNativeSheetView extends FrameLayout {
    interface ActionCallback {
        void onAction(String action, int value);
    }

    private static final float REF_W = 1920f;
    private static final float REF_H = 720f;
    private static final long OPEN_MS = 180L;
    private static final long CLOSE_MS = 140L;
    private static final long SNAP_MS = 160L;
    private static final long DIM_OPEN_MS = 140L;
    private static final long DIM_CLOSE_MS = 120L;
    private static final DecelerateInterpolator OUT_QUINT = new DecelerateInterpolator(2.5f);
    private static final DecelerateInterpolator OUT_CUBIC = new DecelerateInterpolator(1.5f);

    private final ActionCallback callback;
    private final View dimView;
    private final FrameLayout sheetBox;
    private final View grabBar;
    private final View hrLine;
    private final View[] seps = new View[2];

    // 좌석 9개 (drv h/v, rl h/v, wheel, rr h/v, ast h/v)
    private final TextView[] groupLabels = new TextView[5];
    private final SeatBtn[] seatBtns = new SeatBtn[9];
    // 온도 2개
    private final FrameLayout drvTempBox, astTempBox;
    private final TextView drvTempVal, astTempVal, drvTempLbl, astTempLbl;
    private final View drvUpBtn, drvDnBtn, astUpBtn, astDnBtn;
    // 풍량 + AUTO + 바람 방향
    private final FrameLayout fanBox;
    private final TextView fanVal;
    private final View fanMinusBtn, fanPlusBtn;
    private final AutoBtn autoBtn;
    private final ModeBtn modeBtn;
    // 하단 칩 7개 (ac, sync, defog, rdefog, intake, aircln, off)
    private final ChipBtn[] chipBtns = new ChipBtn[7];
    private final TextView noteView;

    private ClimateState state = ClimateState.EMPTY;
    private boolean dayTheme;
    private boolean closing;
    private boolean noSeats;
    private float scale = 1f;
    private int sheetHpx = 612;
    private ObjectAnimator openAnim;

    // 아래로 끌어 닫기
    private float dragY0;
    private float dragOffset;
    private boolean dragging;
    private VelocityTracker velocityTracker;

    ClimateNativeSheetView(Context context, boolean initialDay, ActionCallback cb) {
        super(context);
        this.dayTheme = initialDay;
        this.callback = cb;

        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int sw = Math.max(dm.widthPixels, dm.heightPixels);
        scale = sw > 0 ? (sw / REF_W) : 1f;

        dimView = new View(context);
        dimView.setBackgroundColor(0x94000000);
        dimView.setAlpha(0f);
        dimView.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { animateClose(); }
        });
        addView(dimView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        sheetBox = new FrameLayout(context);
        sheetBox.setClickable(true);
        LayoutParams sp = new LayoutParams(px(1776), px(612));
        sp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        addView(sheetBox, sp);

        // 손잡이
        grabBar = new View(context);
        place(grabBar, 840, 12, 96, 6);

        // 구분선
        for (int i = 0; i < 2; i++) {
            seps[i] = new View(context);
            place(seps[i], i == 0 ? 434 : 1342, 80, 1, 190);
        }
        hrLine = new View(context);
        place(hrLine, 40, 306, 1696, 1);

        // 위 줄: 좌석 그룹 라벨 & 버튼
        String[] gNames = {"운전석", "뒷좌석 왼쪽", "핸들", "뒷좌석 오른쪽", "조수석"};
        int[][] gRects = {{60, 352}, {457, 312}, {813, 150}, {1007, 312}, {1364, 352}};
        for (int i = 0; i < 5; i++) {
            TextView tv = makeText(context, UiText.t(context, gNames[i]), 26, false);
            tv.setGravity(Gravity.CENTER);
            groupLabels[i] = tv;
            place(tv, gRects[i][0], 46, gRects[i][1], 38);
        }

        // 0:drv-h, 1:drv-v, 2:rl-h, 3:rl-v, 4:wheel, 5:rr-h, 6:rr-v, 7:ast-h, 8:ast-v
        int[] sx = {60, 242, 457, 619, 813, 1007, 1169, 1364, 1546};
        int[] sws = {170, 170, 150, 150, 150, 150, 150, 170, 170};
        final String[] sActs = {
            "seat-drv-heat", "seat-drv-vent",
            "seat-rl-heat", "seat-rl-vent",
            "wheel",
            "seat-rr-heat", "seat-rr-vent",
            "seat-ast-heat", "seat-ast-vent"
        };
        int[] sKinds = {0, 1, 0, 1, 2, 0, 1, 0, 1}; // 0=heat, 1=vent, 2=wheel
        for (int i = 0; i < 9; i++) {
            final int idx = i;
            SeatBtn b = new SeatBtn(context, sKinds[i]);
            b.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    if (idx == 4) { dispatch("wheel", 0); return; }
                    int cur = seatRawValue(idx);
                    dispatch(sActs[idx], cur >= 0 ? cur : 2);
                }
            });
            seatBtns[i] = b;
            place(b, sx[i], 96, sws[i], 150);
        }

        // 운전석 온도
        drvTempBox = new FrameLayout(context);
        place(drvTempBox, 60, 330, 240, 260);
        drvUpBtn = makeTempArrow(context, true, "temp-dr", 1);
        placeIn(drvTempBox, drvUpBtn, 88, 0, 64, 64);
        drvTempVal = makeText(context, "--", 68, false);
        drvTempVal.setGravity(Gravity.CENTER);
        placeIn(drvTempBox, drvTempVal, 0, 64, 240, 100);
        drvDnBtn = makeTempArrow(context, false, "temp-dr", 2);
        placeIn(drvTempBox, drvDnBtn, 88, 164, 64, 64);
        drvTempLbl = makeText(context, UiText.t(context, "운전석"), 24, false);
        drvTempLbl.setGravity(Gravity.CENTER);
        placeIn(drvTempBox, drvTempLbl, 0, 232, 240, 32);

        // 조수석 온도
        astTempBox = new FrameLayout(context);
        place(astTempBox, 1476, 330, 240, 260);
        astUpBtn = makeTempArrow(context, true, "temp-ps", 1);
        placeIn(astTempBox, astUpBtn, 88, 0, 64, 64);
        astTempVal = makeText(context, "--", 68, false);
        astTempVal.setGravity(Gravity.CENTER);
        placeIn(astTempBox, astTempVal, 0, 64, 240, 100);
        astDnBtn = makeTempArrow(context, false, "temp-ps", 2);
        placeIn(astTempBox, astDnBtn, 88, 164, 64, 64);
        astTempLbl = makeText(context, UiText.t(context, "조수석"), 24, false);
        astTempLbl.setGravity(Gravity.CENTER);
        placeIn(astTempBox, astTempLbl, 0, 232, 240, 32);

        // 풍량 바 + AUTO
        fanBox = new FrameLayout(context);
        place(fanBox, 578, 372, 460, 88);
        fanMinusBtn = makeRoundTextBtn(context, "−", 36, new OnClickListener() {
            @Override public void onClick(View v) { stepFan(-1); }
        });
        placeIn(fanBox, fanMinusBtn, 14, 14, 60, 60);
        FanIconView fanIcon = new FanIconView(context);
        placeIn(fanBox, fanIcon, 110, 15, 58, 58);
        fanVal = makeText(context, "-", 50, false);
        fanVal.setGravity(Gravity.CENTER);
        placeIn(fanBox, fanVal, 178, 10, 64, 68);
        fanPlusBtn = makeRoundTextBtn(context, "+", 36, new OnClickListener() {
            @Override public void onClick(View v) { stepFan(1); }
        });
        placeIn(fanBox, fanPlusBtn, 266, 14, 60, 60);
        autoBtn = new AutoBtn(context);
        autoBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { dispatch("auto", state.auto == 1 ? 1 : 0); }
        });
        placeIn(fanBox, autoBtn, 338, 14, 108, 60);

        // 바람 방향 버튼
        modeBtn = new ModeBtn(context);
        modeBtn.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                int m = state.mode;
                dispatch("mode", m >= 1 && m < 4 ? m + 1 : 1);
            }
        });
        place(modeBtn, 1078, 372, 120, 88);

        // 하단 칩 7개
        final String[] chipKeys = {"ac", "sync", "defog", "rdefog", "intake", "aircln", "off"};
        final String[] chipLabels = {"A/C", "SYNC", "FRONT", "REAR", "외기", "청정", "OFF"};
        for (int i = 0; i < 7; i++) {
            final String key = chipKeys[i];
            ChipBtn cbBtn = new ChipBtn(context, chipLabels[i]);
            cbBtn.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    int cur = 0;
                    if ("ac".equals(key)) cur = state.ac == 1 ? 1 : 0;
                    else if ("sync".equals(key)) cur = state.sync == 1 ? 1 : 0;
                    else if ("defog".equals(key)) cur = state.defog == 1 ? 1 : 0;
                    else if ("rdefog".equals(key)) cur = state.rearDefog == 1 ? 1 : 0;
                    else if ("intake".equals(key)) cur = state.intake == 1 ? 1 : 0;
                    else if ("aircln".equals(key)) cur = state.airClean == 1 ? 1 : 0;
                    dispatch(key, cur);
                }
            });
            chipBtns[i] = cbBtn;
            place(cbBtn, 440 + i * 148, 498, 136, 84);
        }

        noteView = makeText(context, "", 20, false);
        noteView.setGravity(Gravity.CENTER);
        noteView.setVisibility(GONE);
        place(noteView, 40, 582, 1696, 28);

        applyThemeColors();
        applyState(ClimateState.EMPTY);
    }

    private int px(float ref) {
        return Math.max(1, Math.round(ref * scale));
    }

    private void place(View v, float x, float y, float w, float h) {
        placeIn(sheetBox, v, x, y, w, h);
    }

    private void placeIn(FrameLayout parent, View v, float x, float y, float w, float h) {
        LayoutParams lp = new LayoutParams(px(w), px(h));
        lp.leftMargin = px(x);
        lp.topMargin = px(y);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        parent.addView(v, lp);
    }

    private void moveView(View v, float x, float y, float w) {
        LayoutParams lp = (LayoutParams) v.getLayoutParams();
        boolean changed = false;
        int nx = px(x), ny = px(y), nw = px(w);
        if (lp.leftMargin != nx) { lp.leftMargin = nx; changed = true; }
        if (lp.topMargin != ny) { lp.topMargin = ny; changed = true; }
        if (w > 0 && lp.width != nw) { lp.width = nw; changed = true; }
        if (changed) v.setLayoutParams(lp);
    }

    private static Typeface uiFont;
    private static Typeface loadUiFont(Context ctx) {
        if (uiFont != null) return uiFont;
        try {
            uiFont = Typeface.createFromAsset(ctx.getAssets(), "fonts/K8Ui-Medium.ttf");
        } catch (Throwable ignored) {
            try {
                uiFont = Typeface.createFromAsset(ctx.getAssets(), "fonts/K8Ui-Regular.ttf");
            } catch (Throwable ignored2) {
                uiFont = Typeface.DEFAULT;
            }
        }
        return uiFont;
    }

    private TextView makeText(Context ctx, String txt, float refSp, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(txt);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, refSp * scale);
        tv.setIncludeFontPadding(false);
        Typeface tf = loadUiFont(ctx);
        if (tf != null) tv.setTypeface(tf);
        else if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private View makeTempArrow(Context ctx, final boolean up, final String action, final int dir) {
        TextView tv = makeText(ctx, up ? "▲" : "▼", 24, false);
        tv.setGravity(Gravity.CENTER);
        tv.setTextColor(up ? 0xFFFF7A3D : 0xFF4FA7F0);
        tv.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { dispatch(action, dir); }
        });
        return tv;
    }

    private View makeRoundTextBtn(Context ctx, String txt, float size, OnClickListener l) {
        TextView tv = makeText(ctx, txt, size, false);
        tv.setGravity(Gravity.CENTER);
        tv.setOnClickListener(l);
        return tv;
    }

    private int seatRawValue(int idx) {
        if (idx <= 1) return state.drv;
        if (idx <= 3) return state.rl;
        if (idx <= 6) return state.rr;
        return state.ast;
    }

    private void stepFan(int delta) {
        int cur = state.blower >= 0 ? state.blower : 0;
        int next = Math.max(1, Math.min(8, cur + delta));
        dispatch("fan", next);
    }

    private void dispatch(String action, int value) {
        if (callback != null) callback.onAction(action, value);
    }

    void setDayTheme(boolean day) {
        if (this.dayTheme == day) return;
        this.dayTheme = day;
        applyThemeColors();
    }

    void refreshLanguage() {
        Context ctx = getContext();
        String[] gNames = {"운전석", "뒷좌석 왼쪽", "핸들", "뒷좌석 오른쪽", "조수석"};
        for (int i = 0; i < 5; i++) groupLabels[i].setText(UiText.t(ctx, gNames[i]));
        drvTempLbl.setText(UiText.t(ctx, "운전석"));
        astTempLbl.setText(UiText.t(ctx, "조수석"));
        applyState(state);
    }

    private void applyThemeColors() {
        boolean d = dayTheme;
        dimView.setBackgroundColor(d ? 0x61141C28 : 0x94000000);
        GradientDrawable sheetBg = new GradientDrawable();
        sheetBg.setColor(d ? 0xFFEEF3F8 : 0xFF262626);
        float r = px(24);
        sheetBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheetBox.setBackground(sheetBg);

        GradientDrawable grabBg = new GradientDrawable();
        grabBg.setColor(d ? 0x40182234 : 0x47FFFFFF);
        grabBg.setCornerRadius(px(3));
        grabBar.setBackground(grabBg);

        int sepColor = d ? 0x24182234 : 0x1AFFFFFF;
        seps[0].setBackgroundColor(sepColor);
        seps[1].setBackgroundColor(sepColor);
        hrLine.setBackgroundColor(sepColor);

        int textMain = d ? 0xFF1B2432 : 0xFFEEF1F4;
        int textSub = d ? 0xFF4A586E : 0xFFA9B0B8;
        for (TextView tv : groupLabels) tv.setTextColor(textSub);
        drvTempVal.setTextColor(textMain);
        astTempVal.setTextColor(textMain);
        drvTempLbl.setTextColor(textSub);
        astTempLbl.setTextColor(textSub);
        fanVal.setTextColor(textMain);
        noteView.setTextColor(d ? 0xFF64748B : 0xFF8D949B);

        GradientDrawable arrBg1 = roundBg(d ? 0xFFFFFFFF : 0xFF1B1B1B, 32, 0);
        GradientDrawable arrBg2 = roundBg(d ? 0xFFFFFFFF : 0xFF1B1B1B, 32, 0);
        GradientDrawable arrBg3 = roundBg(d ? 0xFFFFFFFF : 0xFF1B1B1B, 32, 0);
        GradientDrawable arrBg4 = roundBg(d ? 0xFFFFFFFF : 0xFF1B1B1B, 32, 0);
        drvUpBtn.setBackground(arrBg1);
        drvDnBtn.setBackground(arrBg2);
        astUpBtn.setBackground(arrBg3);
        astDnBtn.setBackground(arrBg4);

        fanBox.setBackground(roundBg(d ? 0xFFFFFFFF : 0xFF1B1B1B, 44, 0));
        ((TextView) fanMinusBtn).setTextColor(textMain);
        ((TextView) fanPlusBtn).setTextColor(textMain);
        fanMinusBtn.setBackground(roundBg(d ? 0xFFE4EAF1 : 0xFF2E2E2E, 30, 0));
        fanPlusBtn.setBackground(roundBg(d ? 0xFFE4EAF1 : 0xFF2E2E2E, 30, 0));

        for (SeatBtn b : seatBtns) b.setDay(d);
        autoBtn.setDay(d);
        modeBtn.setDay(d);
        for (ChipBtn c : chipBtns) c.setDay(d);
        invalidate();
    }

    private GradientDrawable roundBg(int color, float radRef, int strokeColor) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(px(radRef));
        if (strokeColor != 0) gd.setStroke(px(2), strokeColor);
        return gd;
    }

    void applyState(ClimateState st) {
        if (st == null) st = ClimateState.EMPTY;
        this.state = st;

        // 1. 좌석 옵션 가시성 & 단계
        boolean[] vis = new boolean[9];
        vis[0] = ClimateState.hasSeatHeat(st.drvOpt);
        vis[1] = ClimateState.hasSeatVent(st.drvOpt);
        vis[2] = ClimateState.hasSeatHeat(st.rlOpt);
        vis[3] = ClimateState.hasSeatVent(st.rlOpt);
        vis[4] = st.swOpt >= 1;
        vis[5] = ClimateState.hasSeatHeat(st.rrOpt);
        vis[6] = ClimateState.hasSeatVent(st.rrOpt);
        vis[7] = ClimateState.hasSeatHeat(st.astOpt);
        vis[8] = ClimateState.hasSeatVent(st.astOpt);

        int[] opts = {st.drvOpt, st.drvOpt, st.rlOpt, st.rlOpt, st.swOpt, st.rrOpt, st.rrOpt, st.astOpt, st.astOpt};
        int[] raws = {st.drv, st.drv, st.rl, st.rl, st.wheelState, st.rr, st.rr, st.ast, st.ast};
        boolean anySeat = false;
        for (int i = 0; i < 9; i++) {
            seatBtns[i].setVisibility(vis[i] ? VISIBLE : GONE);
            if (!vis[i]) continue;
            anySeat = true;
            if (i == 4) {
                int maxSteps = st.swOpt >= 2 ? 2 : 1;
                int lv = st.wheelState > 0 ? Math.min(maxSteps, st.wheelState) : 0;
                seatBtns[i].update(lv, maxSteps);
            } else {
                int maxSteps = ClimateState.seatSteps(opts[i]);
                boolean isHeat = (i == 0 || i == 2 || i == 5 || i == 7);
                int lv = decodeSeatLevel(raws[i], isHeat, maxSteps);
                seatBtns[i].update(lv, maxSteps);
            }
        }

        // 좌석 그룹 위치 배치
        noSeats = !anySeat;
        int wantH = px(noSeats ? 342 : 612);
        if (sheetHpx != wantH) {
            sheetHpx = wantH;
            LayoutParams lp = (LayoutParams) sheetBox.getLayoutParams();
            lp.height = wantH;
            sheetBox.setLayoutParams(lp);
        }
        hrLine.setVisibility(noSeats ? GONE : VISIBLE);
        if (noSeats) {
            for (TextView gl : groupLabels) gl.setVisibility(GONE);
            seps[0].setVisibility(GONE);
            seps[1].setVisibility(GONE);
        } else {
            int[][] gMap = {{0, 1}, {2, 3}, {4}, {5, 6}, {7, 8}};
            int[][] fixed = {{60, 352}, {457, 312}, {813, 150}, {1007, 312}, {1364, 352}};
            boolean allFull = true;
            int liveCount = 0;
            int[] gW = new int[5];
            int[][] gShown = new int[5][2];
            int[] gShownN = new int[5];
            int totalW = 0;
            for (int g = 0; g < 5; g++) {
                int cnt = 0;
                for (int idx : gMap[g]) {
                    if (vis[idx]) gShown[g][cnt++] = idx;
                }
                gShownN[g] = cnt;
                if (cnt == 0) { allFull = false; continue; }
                liveCount++;
                int bw = (g == 0 || g == 4) ? 170 : 150;
                int w0 = Math.max(g == 2 ? 150 : 312, cnt * bw + (cnt - 1) * 12);
                gW[g] = w0;
                totalW += w0;
            }
            seps[0].setVisibility(allFull ? VISIBLE : GONE);
            seps[1].setVisibility(allFull ? VISIBLE : GONE);
            if (allFull) {
                for (int g = 0; g < 5; g++) {
                    placeSeatGroup(g, fixed[g][0], fixed[g][1], gShown[g], gShownN[g]);
                }
            } else {
                totalW += Math.max(0, liveCount - 1) * 80;
                float left = 888f - totalW / 2f;
                for (int g = 0; g < 5; g++) {
                    if (gShownN[g] == 0) {
                        groupLabels[g].setVisibility(GONE);
                    } else {
                        placeSeatGroup(g, left, gW[g], gShown[g], gShownN[g]);
                        left += gW[g] + 80;
                    }
                }
            }
        }

        // 아래 공조 줄 Y 오프셋 (noSeats 모드 대응)
        moveView(drvTempBox, 60, noSeats ? 44 : 330, 240);
        moveView(astTempBox, 1476, noSeats ? 44 : 330, 240);
        moveView(fanBox, 578, noSeats ? 86 : 372, 460);
        moveView(modeBtn, 1078, noSeats ? 86 : 372, 120);

        // 온도·풍량·AUTO·바람방향
        drvTempVal.setText(formatTemp(st.driver, st.unit));
        astTempVal.setText(formatTemp(st.passenger, st.unit));
        fanVal.setText(st.blower >= 0 ? String.valueOf(st.blower) : "-");
        int autoStep = (st.auto == 1 && st.autoText >= 2 && st.autoText <= 4) ? (st.autoText - 1) : 0;
        autoBtn.update(st.auto == 1, autoStep);
        int curMode = st.defog == 1 ? 5 : (st.mode >= 1 && st.mode <= 4 ? st.mode : (st.mode >= 5 ? 5 : 1));
        modeBtn.setMode(curMode);

        // 하단 칩 가시성 및 중앙 정렬
        boolean showAirCln = st.purifier == 1;
        boolean showRDefog = st.rearDefogOpt != 0;
        boolean[] chipVis = {true, true, true, showRDefog, true, showAirCln, true};
        boolean[] chipOn = {
            st.ac == 1, st.sync == 1, st.defog == 1, st.rearDefog == 1,
            st.intake == 1, st.airClean == 1, st.power == 0
        };
        chipBtns[4].setLabel(UiText.t(getContext(), st.intake == 1 ? "내기" : "외기"));
        chipBtns[5].setLabel(UiText.t(getContext(), "공기청정"));
        int visCnt = 0;
        for (int i = 0; i < 7; i++) if (chipVis[i]) visCnt++;
        float startX = 888f - (visCnt * 136f + Math.max(0, visCnt - 1) * 12f) / 2f;
        float chipY = noSeats ? 212f : 498f;
        int pos = 0;
        for (int i = 0; i < 7; i++) {
            chipBtns[i].setVisibility(chipVis[i] ? VISIBLE : GONE);
            if (chipVis[i]) {
                moveView(chipBtns[i], startX + pos * 148f, chipY, 136f);
                chipBtns[i].setActive(chipOn[i]);
                pos++;
            }
        }

        // 제어 가능 여부 & 안내 문구
        boolean noControl = st.frontMtc == 1 || "none".equals(st.climateMode) || "nodata".equals(st.climateMode)
            || (st.climateMode.isEmpty() && st.frontControl == 0);
        float ctrlAlpha = noControl ? 0.35f : 1f;
        drvUpBtn.setAlpha(ctrlAlpha); drvUpBtn.setEnabled(!noControl);
        drvDnBtn.setAlpha(ctrlAlpha); drvDnBtn.setEnabled(!noControl);
        astUpBtn.setAlpha(ctrlAlpha); astUpBtn.setEnabled(!noControl);
        astDnBtn.setAlpha(ctrlAlpha); astDnBtn.setEnabled(!noControl);
        fanMinusBtn.setAlpha(ctrlAlpha); fanMinusBtn.setEnabled(!noControl);
        fanPlusBtn.setAlpha(ctrlAlpha); fanPlusBtn.setEnabled(!noControl);
        autoBtn.setAlpha(ctrlAlpha); autoBtn.setEnabled(!noControl);
        modeBtn.setAlpha(ctrlAlpha); modeBtn.setEnabled(!noControl);
        for (int i = 0; i < 7; i++) {
            boolean dis = noControl && i != 3; // rdefog 는 예외
            chipBtns[i].setAlpha(dis ? 0.35f : 1f);
            chipBtns[i].setEnabled(!dis);
        }

        Context ctx = getContext();
        String note = "";
        if ("nodata".equals(st.climateMode)) {
            note = UiText.t(ctx, "이 차에서 공조 값을 받지 못해 화면에서 바꿀 수 없습니다. 차량 공조 버튼을 사용해 주세요.");
        } else if (noControl) {
            note = UiText.t(ctx, "이 차는 화면에서 공조를 바꾸는 기능을 지원하지 않습니다.");
        } else if ("vr".equals(st.climateMode)) {
            note = UiText.t(ctx, "차량 음성 연동 경로로 공조를 제어합니다.");
        }
        if (note.isEmpty()) {
            noteView.setVisibility(GONE);
        } else {
            noteView.setText(note);
            moveView(noteView, 40, noSeats ? 302 : 582, 1696);
            noteView.setVisibility(VISIBLE);
        }
    }

    private void placeSeatGroup(int g, float left, float width, int[] shown, int n) {
        groupLabels[g].setVisibility(VISIBLE);
        moveView(groupLabels[g], left, 46, width);
        float bw = (g == 0 || g == 4) ? 170f : 150f;
        if (n == 1) {
            moveView(seatBtns[shown[0]], left + (width - bw) / 2f, 96, bw);
        } else {
            moveView(seatBtns[shown[0]], left, 96, bw);
            moveView(seatBtns[shown[1]], left + width - bw, 96, bw);
        }
    }

    private static int decodeSeatLevel(int raw, boolean heat, int maxSteps) {
        if (raw < 0) return 0;
        if (heat) {
            if (raw == 6 || raw == 7 || raw == 8) return Math.min(maxSteps, raw - 5);
            return 0;
        } else {
            if (raw == 3 || raw == 4 || raw == 5) return Math.min(maxSteps, raw - 2);
            return 0;
        }
    }

    private static String formatTemp(double t, int unit) {
        if (!ClimateState.validCabinTemp(t)) return "--";
        if (unit == 1) {
            if (t >= 32.0) return "HI";
            if (t <= 15.0) return "LO";
            return Math.round(t * 9.0 / 5.0 + 32.0) + "°";
        }
        if (t >= 32.0) return "HI";
        if (t <= 14.5) return "LO";
        return String.format(java.util.Locale.US, "%.1f°", t);
    }

    void animateOpen() {
        closing = false;
        if (openAnim != null) openAnim.cancel();
        sheetBox.setTranslationY(sheetHpx);
        dimView.setAlpha(0f);
        // 첫 레이아웃(onLayout) 직후에 애니메이션을 시작해야 1프레임 점프 없이 60fps로 부드럽게 올라온다.
        sheetBox.post(new Runnable() {
            @Override public void run() {
                if (closing || getWindowToken() == null) return;
                sheetBox.setLayerType(LAYER_TYPE_HARDWARE, null);
                dimView.animate().alpha(1f).setDuration(DIM_OPEN_MS).setInterpolator(OUT_CUBIC).start();
                openAnim = ObjectAnimator.ofFloat(sheetBox, View.TRANSLATION_Y, sheetHpx, 0f);
                openAnim.setDuration(OPEN_MS);
                openAnim.setInterpolator(OUT_QUINT);
                openAnim.addListener(new AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(Animator animation) {
                        sheetBox.setLayerType(LAYER_TYPE_NONE, null);
                    }
                });
                openAnim.start();
            }
        });
    }

    void animateClose() {
        if (closing) return;
        closing = true;
        if (openAnim != null) openAnim.cancel();
        sheetBox.setLayerType(LAYER_TYPE_HARDWARE, null);
        dimView.animate().alpha(0f).setDuration(DIM_CLOSE_MS).setInterpolator(OUT_CUBIC).start();
        openAnim = ObjectAnimator.ofFloat(sheetBox, View.TRANSLATION_Y, sheetBox.getTranslationY(), sheetHpx);
        openAnim.setDuration(CLOSE_MS);
        openAnim.setInterpolator(OUT_CUBIC);
        openAnim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                sheetBox.setLayerType(LAYER_TYPE_NONE, null);
                dispatch("close", 0);
            }
        });
        openAnim.start();
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (closing) return true;
        int act = ev.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN) {
            if (ev.getY() >= getHeight() - sheetHpx) {
                dragY0 = ev.getRawY();
                dragOffset = 0f;
                dragging = false;
                if (velocityTracker != null) velocityTracker.recycle();
                velocityTracker = VelocityTracker.obtain();
                velocityTracker.addMovement(ev);
            }
        } else if (act == MotionEvent.ACTION_MOVE && velocityTracker != null) {
            velocityTracker.addMovement(ev);
            float dy = ev.getRawY() - dragY0;
            if (dy > px(14)) {
                dragging = true;
                return true;
            }
        } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            if (velocityTracker != null) { velocityTracker.recycle(); velocityTracker = null; }
            dragging = false;
        }
        return false;
    }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        if (!dragging) return super.onTouchEvent(ev);
        int act = ev.getActionMasked();
        if (velocityTracker != null) velocityTracker.addMovement(ev);
        if (act == MotionEvent.ACTION_MOVE) {
            dragOffset = Math.max(0f, ev.getRawY() - dragY0);
            sheetBox.setTranslationY(dragOffset);
            dimView.setAlpha(Math.max(0f, 1f - dragOffset / Math.max(1f, sheetHpx)));
            return true;
        } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            float vy = 0f;
            if (velocityTracker != null) {
                velocityTracker.computeCurrentVelocity(1000);
                vy = velocityTracker.getYVelocity();
                velocityTracker.recycle();
                velocityTracker = null;
            }
            dragging = false;
            if (dragOffset > px(90) || (dragOffset > px(28) && vy > px(450))) {
                animateClose();
            } else {
                dimView.animate().alpha(1f).setDuration(DIM_OPEN_MS).setInterpolator(OUT_CUBIC).start();
                sheetBox.animate().translationY(0f).setDuration(SNAP_MS).setInterpolator(OUT_QUINT).start();
            }
            return true;
        }
        return super.onTouchEvent(ev);
    }

    // ── 경량 네이티브 Canvas 버튼들 ──

    private final class SeatBtn extends View {
        private final int kind; // 0=heat, 1=vent, 2=wheel
        private int level, maxSteps = 3;
        private boolean day;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();

        SeatBtn(Context ctx, int kind) {
            super(ctx);
            this.kind = kind;
            setClickable(true);
            p.setTypeface(loadUiFont(ctx));
        }
        void setDay(boolean d) { day = d; invalidate(); }
        void update(int lv, int max) {
            if (level == lv && maxSteps == max) return;
            level = lv; maxSteps = max; invalidate();
        }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), rad = px(16);
            boolean on = level > 0;
            boolean heat = kind != 1;
            int bg = day ? 0xFFFFFFFF : 0xFF1B1B1B;
            int stroke = day ? 0x24182234 : 0x14FFFFFF;
            if (on) {
                bg = heat ? (day ? 0xFFFFF1E9 : 0xFF2A211C) : (day ? 0xFFEAF3FC : 0xFF1B222B);
                stroke = heat ? 0xFFE8743B : 0xFF4A9BE0;
            }
            rf.set(px(1), px(1), w - px(1), h - px(1));
            p.setStyle(Paint.Style.FILL);
            p.setColor(bg);
            c.drawRoundRect(rf, rad, rad, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(px(2));
            p.setColor(stroke);
            c.drawRoundRect(rf, rad, rad, p);

            int ink = day ? 0xFF1E2A3B : 0xFFEEF1F4;
            int accent = on ? (heat ? 0xFFFF7A3D : 0xFF4FA7F0) : ink;
            // 상단 깔끔한 벡터 심볼 (핸들 원형 / 시트 열선·통풍)
            float cx = w * 0.5f, cy = h * 0.34f;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(px(3.2f));
            p.setColor(accent);
            if (kind == 2) {
                float r = px(20);
                c.drawCircle(cx, cy, r, p);
                c.drawLine(cx - r * 0.85f, cy - r * 0.1f, cx + r * 0.85f, cy - r * 0.1f, p);
                c.drawLine(cx, cy, cx, cy + r * 0.9f, p);
            } else {
                // 간결한 시트 윤곽선 + 열선(물결) / 통풍(팬 날개)
                float sx = cx - px(16), sy = cy + px(12);
                c.drawLine(sx, sy - px(24), sx + px(8), sy, p);
                c.drawLine(sx + px(8), sy, sx + px(28), sy, p);
                p.setStrokeWidth(px(2.4f));
                if (kind == 0) {
                    for (int k = 0; k < 3; k++) {
                        float wx = cx + px(-2 + k * 9);
                        c.drawLine(wx, sy - px(18), wx, sy - px(6), p);
                    }
                } else {
                    float fx = cx + px(12), fy = sy - px(13), fr = px(8);
                    c.drawCircle(fx, fy, fr, p);
                    c.drawLine(fx - fr, fy, fx + fr, fy, p);
                    c.drawLine(fx, fy - fr, fx, fy + fr, p);
                }
            }

            // 라벨
            p.setStyle(Paint.Style.FILL);
            p.setColor(accent);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(px(21));
            String lbl = kind == 0 ? UiText.t(getContext(), "열선") : (kind == 1 ? UiText.t(getContext(), "통풍") : UiText.t(getContext(), "핸들"));
            c.drawText(lbl, w * 0.5f, h * 0.67f, p);

            // 단계 바
            int barOff = day ? 0xFFC9D1DC : 0xFF4A4A4A;
            int barOn = heat ? 0xFFFF7A3D : (day ? 0xFF3A8FDC : 0xFF4FA7F0);
            float bw = maxSteps == 1 ? px(44) : (maxSteps == 2 ? px(38) : px(28));
            float gap = maxSteps == 2 ? px(12) : px(8);
            float total = maxSteps * bw + (maxSteps - 1) * gap;
            float bx = (w - total) * 0.5f;
            float by = h - px(26);
            float bh = px(6);
            for (int i = 0; i < maxSteps; i++) {
                p.setColor(i < level ? barOn : barOff);
                rf.set(bx + i * (bw + gap), by, bx + i * (bw + gap) + bw, by + bh);
                c.drawRoundRect(rf, bh * 0.5f, bh * 0.5f, p);
            }
        }
    }

    private final class AutoBtn extends View {
        private boolean on, day;
        private int step;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();

        AutoBtn(Context ctx) { super(ctx); setClickable(true); p.setTypeface(loadUiFont(ctx)); }
        void setDay(boolean d) { day = d; invalidate(); }
        void update(boolean active, int s) {
            if (on == active && step == s) return;
            on = active; step = s; invalidate();
        }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), rad = h * 0.5f;
            rf.set(px(1), px(1), w - px(1), h - px(1));
            p.setStyle(Paint.Style.FILL);
            p.setColor(day ? 0xFFE4EAF1 : 0xFF2E2E2E);
            c.drawRoundRect(rf, rad, rad, p);
            if (on) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(px(2));
                p.setColor(0xFF1E8A79);
                c.drawRoundRect(rf, rad, rad, p);
            }
            p.setStyle(Paint.Style.FILL);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(px(23));
            p.setColor(on ? (day ? 0xFF1B2432 : 0xFFEEF1F4) : (day ? 0xFF4A586E : 0xFFC3C9CF));
            c.drawText("AUTO", w * 0.5f, on ? h * 0.52f : h * 0.62f, p);
            if (on) {
                float bw = px(14), gap = px(5), total = 3 * bw + 2 * gap, bx = (w - total) * 0.5f, by = h - px(14), bh = px(4);
                for (int i = 0; i < 3; i++) {
                    p.setColor(i < step ? (day ? 0xFF1F9E8A : 0xFF2FBFA8) : (day ? 0xFFC9D1DC : 0xFF4A4A4A));
                    rf.set(bx + i * (bw + gap), by, bx + i * (bw + gap) + bw, by + bh);
                    c.drawRoundRect(rf, bh * 0.5f, bh * 0.5f, p);
                }
            }
        }
    }

    private final class ModeBtn extends View {
        private int mode = 1;
        private boolean day;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();

        ModeBtn(Context ctx) { super(ctx); setClickable(true); p.setTypeface(loadUiFont(ctx)); }
        void setDay(boolean d) { day = d; invalidate(); }
        void setMode(int m) { if (mode != m) { mode = m; invalidate(); } }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), rad = px(14);
            rf.set(px(1), px(1), w - px(1), h - px(1));
            p.setStyle(Paint.Style.FILL);
            p.setColor(day ? 0xFFFFFFFF : 0xFF1B1B1B);
            c.drawRoundRect(rf, rad, rad, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(px(2));
            p.setColor(day ? 0x24182234 : 0x14FFFFFF);
            c.drawRoundRect(rf, rad, rad, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(day ? 0xFF1E2A3B : 0xFFEEF1F4);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(px(22));
            String[] labels = {"", "정면", "정면·발", "발", "유리·발", "유리"};
            String txt = (mode >= 1 && mode <= 5) ? UiText.t(getContext(), labels[mode]) : UiText.t(getContext(), "바람");
            c.drawText(txt, w * 0.5f, h * 0.58f, p);
        }
    }

    private final class FanIconView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF blade = new RectF();
        FanIconView(Context ctx) { super(ctx); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w * 0.5f, cy = h * 0.5f, r = Math.min(w, h) * 0.36f;
            p.setStyle(Paint.Style.FILL);
            p.setColor(dayTheme ? 0xFF1E2A3B : 0xFFEEF1F4);
            blade.set(cx - r * 0.34f, cy - r * 1.15f, cx + r * 0.34f, cy - r * 0.15f);
            for (int i = 0; i < 4; i++) {
                c.save();
                c.rotate(i * 90f, cx, cy);
                c.drawOval(blade, p);
                c.restore();
            }
            c.drawCircle(cx, cy, r * 0.24f, p);
        }
    }

    private final class ChipBtn extends View {
        private String label;
        private boolean active, day;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();

        ChipBtn(Context ctx, String label) {
            super(ctx);
            this.label = label;
            setClickable(true);
            p.setTypeface(loadUiFont(ctx));
        }
        void setDay(boolean d) { day = d; invalidate(); }
        void setLabel(String l) { if (!l.equals(label)) { label = l; invalidate(); } }
        void setActive(boolean a) { if (active != a) { active = a; invalidate(); } }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), rad = px(14);
            rf.set(px(1), px(1), w - px(1), h - px(1));
            p.setStyle(Paint.Style.FILL);
            p.setColor(active ? (day ? 0xFFE3F4F1 : 0xFF1B2A27) : (day ? 0xFFFFFFFF : 0xFF1B1B1B));
            c.drawRoundRect(rf, rad, rad, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(px(2));
            p.setColor(active ? 0xFF1E8A79 : (day ? 0x24182234 : 0x14FFFFFF));
            c.drawRoundRect(rf, rad, rad, p);

            p.setStyle(Paint.Style.FILL);
            p.setColor(day ? 0xFF1B2432 : 0xFFEEF1F4);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(px(label.length() > 4 ? 22 : 26));
            c.drawText(label, w * 0.5f, h * 0.58f, p);

            if (active) {
                p.setColor(day ? 0xFF1F9E8A : 0xFF2FBFA8);
                float bw = px(36), bh = px(4);
                rf.set((w - bw) * 0.5f, h - px(14), (w + bw) * 0.5f, h - px(14) + bh);
                c.drawRoundRect(rf, bh * 0.5f, bh * 0.5f, p);
            }
        }
    }
}
