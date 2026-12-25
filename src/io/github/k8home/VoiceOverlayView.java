package io.github.k8home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 1.0.83: neev-c5g VoiceSkin / VoiceSceneGate 스타일의 지도 위 상단 가운데 음성명령 pill 오버레이.
 * - MAINMENU / PARTIAL_RESULT / NO_RECOG_EXIT 단계에서만 표시하고 결과 목록(LIST) 진입 시 즉시 숨겨 순정 목록에 양보한다.
 * - 왼쪽 4개 점 물결(wave) 애니메이션 + 한 줄 인식 문구 + 오른쪽 닫기(✕).
 */
final class VoiceOverlayView extends LinearLayout {
    private static final int REFERENCE_WIDTH = 1920;

    private final GradientDrawable bgDrawable;
    private final GradientDrawable closeBgDrawable;
    private final WaveDotsView waveView;
    private final TextView textView;
    private final TextView closeView;
    private int appliedNight = -1;

    VoiceOverlayView(Context context, int displayWidth, OnClickListener onClose) {
        super(context);
        float s = displayWidth / (float) REFERENCE_WIDTH;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(Math.round(24f * s), 0, Math.round(16f * s), 0);

        bgDrawable = new GradientDrawable();
        bgDrawable.setCornerRadius(36f * s);
        setBackground(bgDrawable);

        waveView = new WaveDotsView(context, s);
        LinearLayout.LayoutParams waveLp = new LinearLayout.LayoutParams(
            Math.round(78f * s), Math.round(44f * s));
        waveLp.rightMargin = Math.round(16f * s);
        addView(waveView, waveLp);

        textView = new TextView(context);
        textView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26f * s);
        textView.setSingleLine(true);
        textView.setEllipsize(TextUtils.TruncateAt.END);
        textView.setText(UiText.t(context, "말씀해 주세요"));
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        textLp.rightMargin = Math.round(14f * s);
        addView(textView, textLp);

        closeView = new TextView(context);
        closeView.setText("✕");
        closeView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f * s);
        closeView.setGravity(Gravity.CENTER);
        closeBgDrawable = new GradientDrawable();
        closeBgDrawable.setShape(GradientDrawable.OVAL);
        closeView.setBackground(closeBgDrawable);
        closeView.setOnClickListener(onClose);
        int clsSz = Math.round(44f * s);
        addView(closeView, new LinearLayout.LayoutParams(clsSz, clsSz));

        setNight(false);
    }

    static int widthPx(int displayWidth) {
        return Math.round(640f * (displayWidth / (float) REFERENCE_WIDTH));
    }

    static int heightPx(int displayWidth) {
        return Math.round(72f * (displayWidth / (float) REFERENCE_WIDTH));
    }

    /**
     * VoiceSceneGate 규칙: MAINMENU · PARTIAL_RESULT · NO_RECOG_EXIT(또는 씬 미지정 초기 상태)만 커스텀 pill 표시.
     * 결과 목록(LIST/SELECT/CONFIRM/GUIDE 등)은 순정 화면을 가리지 않도록 false 반환.
     */
    static boolean shouldShowForScene(String scene) {
        if (scene == null) return true;
        String u = scene.trim().toUpperCase(java.util.Locale.US);
        if (u.isEmpty()) return true;
        if (u.contains("LIST") || u.contains("SELECT") || u.contains("CHOICE")
                || u.contains("CONFIRM") || u.contains("CANDIDATE") || u.contains("RESULT_VIEW")) {
            return false;
        }
        return u.contains("MAINMENU") || u.contains("PARTIAL") || u.contains("NO_RECOG")
            || u.contains("LISTEN") || u.contains("PROMPT") || u.contains("IDLE");
    }

    void setNight(boolean night) {
        int n = night ? 1 : 0;
        if (n == appliedNight) return;
        appliedNight = n;
        if (night) {
            bgDrawable.setColor(0xf21b1a1b);
            bgDrawable.setStroke(2, 0x55ffffff);
            textView.setTextColor(0xfff4f2ef);
            closeBgDrawable.setColor(0xff2f2e2d);
            closeView.setTextColor(0xffe4e2df);
        } else {
            bgDrawable.setColor(0xf2686765);
            bgDrawable.setStroke(2, 0x44ffffff);
            textView.setTextColor(0xfff4f2ef);
            closeBgDrawable.setColor(0xff525150);
            closeView.setTextColor(0xfff4f2ef);
        }
    }

    void update(String text, boolean listening) {
        String clean = text == null ? "" : text.trim();
        // 1.0.146: 동일 텍스트면 재레이아웃·리페인트 생략
        String nextText = clean.isEmpty() ? UiText.t(getContext(), listening ? "말씀해 주세요" : "음성을 인식하지 못했습니다") : clean;
        if (!nextText.equals(textView.getText().toString())) {
            textView.setText(nextText);
        }
        waveView.setAnimating(listening);
    }

    @Override protected void onDetachedFromWindow() {
        waveView.setAnimating(false);
        super.onDetachedFromWindow();
    }

    private static final class WaveDotsView extends View {
        private static final int[] COLORS = { 0xff26b7a0, 0xff2bb8e8, 0xff5a8dee, 0xff8b7cf6 };
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float scale;
        private boolean animating;
        private long startAt;
        private final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!animating) return;
                invalidate();
                postOnAnimationDelayed(this, 20L);   // 1.0.152: 두 화면 주기마다(고른 간격). 33ms 타이머는 주기와 어긋나 끊겨 보였다
            }
        };

        WaveDotsView(Context context, float scale) {
            super(context);
            this.scale = scale;
            paint.setStyle(Paint.Style.FILL);
        }

        void setAnimating(boolean on) {
            if (animating == on) return;
            animating = on;
            removeCallbacks(tick);
            if (on) {
                startAt = SystemClock.uptimeMillis();
                post(tick);
            } else {
                invalidate();
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cy = h * 0.5f;
            float r = Math.max(3f, 5.2f * scale);
            float step = w / 4f;
            float amp = animating ? 7.5f * scale : 0f;
            double t = animating ? (SystemClock.uptimeMillis() - startAt) * 0.0068 : 0.0;
            for (int i = 0; i < COLORS.length; i++) {
                float cx = step * (i + 0.5f);
                float dy = (float) (Math.sin(t - i * 0.85) * amp);
                paint.setColor(COLORS[i]);
                canvas.drawCircle(cx, cy + dy, r, paint);
            }
        }

        @Override protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            if (visibility != VISIBLE) {
                removeCallbacks(tick);
            } else if (animating) {
                removeCallbacks(tick);
                post(tick);
            }
        }

        @Override protected void onDetachedFromWindow() {
            animating = false;
            removeCallbacks(tick);
            super.onDetachedFromWindow();
        }
    }
}
