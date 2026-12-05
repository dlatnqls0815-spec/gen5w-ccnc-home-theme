package io.github.k8home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.view.View;

/**
 * 홈 지도 카드 왼쪽 위 현재 속도(기아 ccNC 실차 사진 2026-12-03 "127": 단위 없이 굵은 흰 숫자).
 * 사진 실측(지도 칸 높이 h 기준): 숫자 높이 0.10h, 왼쪽 0.07h, 위 0.084h.
 * 순정 지도(TextureView) 위에 같은 칸으로 얹고 터치는 받지 않는다(아래 지도 카드로 그대로).
 * 값은 HomeActivity 가 CAN 차속(VehicleSpeed, 계기판과 같은 값)을 0.25초마다 읽어 준다. 같으면 다시 그리지 않는다.
 */
final class MapMotionView extends View {
    private final Paint speedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect digits = new Rect();
    private int kmh = -1;

    MapMotionView(Context context) {
        super(context);
        setClickable(false);
        setFocusable(false);
        setWillNotDraw(false);
        speedPaint.setColor(Color.WHITE);
        speedPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        speedPaint.setShadowLayer(4f, 0f, 1f, 0xCC000000);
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
        // 숫자 실제 높이가 0.10h 가 되게 글자 크기를 맞춘다(글꼴마다 숫자 높이 비율이 달라 "0" 으로 잰다).
        speedPaint.setTextSize(100f);
        speedPaint.getTextBounds("0", 0, 1, digits);
        float digitHeight = Math.max(1, digits.height());
        speedPaint.setTextSize(100f * (h * 0.10f) / digitHeight);
        speedPaint.getTextBounds("0", 0, 1, digits);
        float left = h * 0.07f, top = h * 0.084f;
        canvas.drawText(text, left - digits.left, top - digits.top, speedPaint);
    }
}
