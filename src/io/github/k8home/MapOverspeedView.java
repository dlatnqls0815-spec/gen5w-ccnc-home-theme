package io.github.k8home;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.util.Log;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;

/**
 * 1.0.142: 홈 지도 카드 내부 전용 과속 경고 빨간색 깜빡임 오버레이.
 *
 * - mapSlot 내부에서 지도(Map2dView/StockMapPreview) 위, MapMotionView(속도·단속·TBT·차선·축척) 아래에 배치한다.
 * - mapSlot 의 경계·상단 둥근 모서리 클립(cornerPath)과 mapClip 안에 갇히므로 지도 밖(하단바·공조바·분할·앨범·TBT 카드)으로
 *   전혀 번지지 않는다.
 * - 활성 중에는 LAYER_TYPE_HARDWARE 에 1회만 그린 뒤 View.ALPHA 만 ObjectAnimator 로 GPU 합성한다
 *   (프레임당 onDraw 재호출·리레이아웃·힙 할당 0회). 비활성·화면 가림·해제 시 즉시 애니메이션을 취소하고
 *   하드웨어 레이어를 해제(LAYER_TYPE_NONE)해 GPU 메모리와 잔상을 남기지 않는다.
 */
final class MapOverspeedView extends View {
    private static final String TAG = "K8Home";
    static final float MIN_ALPHA = 0.14f;
    static final float MAX_ALPHA = 1.0f;
    static final long HALF_CYCLE_MS = 520L;

    // 야간/주간 빨간색 강도: 지도 도로·경로선·글자 시인성을 유지하면서 전체 깜빡임을 명확히 인지.
    private static final int NIGHT_FILL = 0x52D91A1A;
    private static final int NIGHT_EDGE = 0x85E51A1A;
    private static final int NIGHT_BORDER = 0xADFF5252;
    private static final int DAY_FILL = 0x60E51A1A;
    private static final int DAY_EDGE = 0x96E51818;
    private static final int DAY_BORDER = 0xC4FF3838;

    private final Paint fillPaint = new Paint();
    private final Paint edgePaint = new Paint();
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private LinearGradient gradTop, gradBottom, gradLeft, gradRight;
    private int shaderW, shaderH;
    private boolean shaderDay;
    private boolean shadersValid;

    private boolean overspeed;
    private boolean hostActive = true;
    private boolean attached;
    private boolean dayMode;
    private boolean flashing;
    private int drawCount;
    private ObjectAnimator pulseAnim;

    MapOverspeedView(Context context) {
        super(context);
        setClickable(false);
        setFocusable(false);
        setWillNotDraw(false);
        setVisibility(View.GONE);
        setAlpha(0f);
        fillPaint.setStyle(Paint.Style.FILL);
        edgePaint.setStyle(Paint.Style.FILL);
        borderPaint.setStyle(Paint.Style.STROKE);
        applyColors();
    }

    private void applyColors() {
        fillPaint.setColor(dayMode ? DAY_FILL : NIGHT_FILL);
        borderPaint.setColor(dayMode ? DAY_BORDER : NIGHT_BORDER);
    }

    /** 과속 경보 ON/OFF. 해제 시 즉시 사라지고 타이머·GPU 레이어를 반환한다. */
    void setOverspeed(boolean active) {
        if (overspeed == active) return;
        overspeed = active;
        syncState();
    }

    /** 홈 지도 표시/활성 여부(onPause, 다른 앱 전환, 슬라이드 숨김 등). 꺼지면 즉시 애니메이션 중지. */
    void setHostActive(boolean active) {
        if (hostActive == active) return;
        hostActive = active;
        syncState();
    }

    /** 주간/야간 모드에 맞춰 빨간색 강도를 조정한다. */
    void setDayMode(boolean day) {
        if (dayMode == day) return;
        dayMode = day;
        applyColors();
        shadersValid = false;
        if (flashing) invalidate();
    }

    boolean isOverspeed() {
        return overspeed;
    }

    boolean isFlashing() {
        return flashing;
    }

    boolean isDayMode() {
        return dayMode;
    }

    int getDrawCount() {
        return drawCount;
    }

    /** Activity 종료 시 호출해 모든 애니메이션·GPU 레이어를 즉시 정리한다. */
    void stopAndRelease() {
        overspeed = false;
        hostActive = false;
        stopFlash();
        pulseAnim = null;
    }

    private void syncState() {
        boolean want = overspeed && hostActive && attached;
        if (want) startFlash();
        else stopFlash();
    }

    private void startFlash() {
        if (flashing) return;
        flashing = true;
        setVisibility(View.VISIBLE);
        if (getLayerType() != View.LAYER_TYPE_HARDWARE) {
            setLayerType(View.LAYER_TYPE_HARDWARE, null);
        }
        setAlpha(MIN_ALPHA);
        if (pulseAnim == null) {
            pulseAnim = ObjectAnimator.ofFloat(this, View.ALPHA, MIN_ALPHA, MAX_ALPHA);
            pulseAnim.setDuration(HALF_CYCLE_MS);
            pulseAnim.setRepeatCount(ValueAnimator.INFINITE);
            pulseAnim.setRepeatMode(ValueAnimator.REVERSE);
            pulseAnim.setInterpolator(new AccelerateDecelerateInterpolator());
        } else {
            pulseAnim.cancel();
        }
        pulseAnim.start();
        Log.i(TAG, "home map overspeed flash=on day=" + dayMode + " layer=" + getLayerType());
    }

    private void stopFlash() {
        boolean was = flashing;
        flashing = false;
        if (pulseAnim != null) pulseAnim.cancel();
        setAlpha(0f);
        if (getLayerType() != View.LAYER_TYPE_NONE) {
            setLayerType(View.LAYER_TYPE_NONE, null);
        }
        if (getVisibility() != View.GONE) {
            setVisibility(View.GONE);
        }
        if (was) {
            Log.i(TAG, "home map overspeed flash=off draws=" + drawCount);
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        syncState();
    }

    @Override protected void onDetachedFromWindow() {
        attached = false;
        stopFlash();
        super.onDetachedFromWindow();
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w != oldw || h != oldh) shadersValid = false;
    }

    private void ensureShaders(int w, int h) {
        if (shadersValid && shaderW == w && shaderH == h && shaderDay == dayMode) return;
        int edge = dayMode ? DAY_EDGE : NIGHT_EDGE;
        int clear = edge & 0x00FFFFFF;
        float depth = Math.max(12f, Math.min(w, h) * 0.13f);
        gradTop = new LinearGradient(0f, 0f, 0f, depth, edge, clear, Shader.TileMode.CLAMP);
        gradBottom = new LinearGradient(0f, h, 0f, h - depth, edge, clear, Shader.TileMode.CLAMP);
        gradLeft = new LinearGradient(0f, 0f, depth, 0f, edge, clear, Shader.TileMode.CLAMP);
        gradRight = new LinearGradient(w, 0f, w - depth, 0f, edge, clear, Shader.TileMode.CLAMP);
        borderPaint.setStrokeWidth(Math.max(2f, Math.min(w, h) * 0.006f));
        shaderW = w;
        shaderH = h;
        shaderDay = dayMode;
        shadersValid = true;
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0 || !flashing) return;
        drawCount++;
        ensureShaders(w, h);
        // 1) 지도 내부 전체 빨간색 틴트
        canvas.drawRect(0f, 0f, w, h, fillPaint);
        // 2) 사방 가장자리 안쪽 빨간 글로우 (가운데 도로·경로 가독성 유지 + 전체 깜빡임 강조)
        float depth = Math.max(12f, Math.min(w, h) * 0.13f);
        edgePaint.setShader(gradTop);
        canvas.drawRect(0f, 0f, w, depth, edgePaint);
        edgePaint.setShader(gradBottom);
        canvas.drawRect(0f, h - depth, w, h, edgePaint);
        edgePaint.setShader(gradLeft);
        canvas.drawRect(0f, 0f, depth, h, edgePaint);
        edgePaint.setShader(gradRight);
        canvas.drawRect(w - depth, 0f, w, h, edgePaint);
        // 3) 지도 경계 안쪽 얇은 빨간 테두리
        float inset = borderPaint.getStrokeWidth() * 0.5f;
        canvas.drawRect(inset, inset, w - inset, h - inset, borderPaint);
    }
}
