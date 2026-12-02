package io.github.k8home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/**
 * Small square button at the corner of the stock turn-by-turn box: opens or closes the stock navigation's
 * guidance list, whose own button is hidden under the theme's navigation row. Drawn here (no image assets):
 * a dark rounded square with a thin outline; "list" lines with an arrow pointing to where the list goes.
 *
 * The window is 48 units wide whatever the screen scale is (48 * screenWidth / 1920), so the icon is laid
 * out on that 48 unit grid. Stroke widths are rounded to whole device pixels and the straight lines are put
 * on the pixel grid: a fractional stroke (2.6 * 0.75 = 1.95px) is drawn across two half lit pixel rows and
 * looks soft and uneven, and that happens at every scale.
 *
 * The arrow direction is our own guess. The stock list state cannot be read from outside the navi app, so
 * NavBarService flips it on every successful tap; see NavBarService.syncGuide and toggleGuide.
 */
final class GuideButton extends View {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private boolean expanded, pressed;

    GuideButton(Context context) {
        super(context);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        setContentDescription("길안내 목록 펼치기 또는 접기");
    }

    void setExpanded(boolean value) {
        if (expanded == value) return;
        expanded = value;
        invalidate();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            pressed = true;
            invalidate();
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            pressed = false;
            invalidate();
            if (action == MotionEvent.ACTION_UP) performClick();
        }
        return true;
    }

    @Override public boolean performClick() {
        return super.performClick();
    }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float u = unit(w, h);
        float outline = strokePx(1f, u);
        float inner = strokePx(2.8f, u);
        box.set(outline / 2, outline / 2, w - outline / 2, h - outline / 2);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(pressed ? 0xf035404d : 0xe21e252e);
        canvas.drawRoundRect(box, 9 * u, 9 * u, fill);
        fill.setStyle(Paint.Style.STROKE);
        fill.setStrokeWidth(outline);
        fill.setColor(0x998c9aa6);
        canvas.drawRoundRect(box, 9 * u, 9 * u, fill);

        line.setStrokeWidth(inner);
        line.setColor(0xfff2f5f7);
        // 순정 ccNC 길안내 상세 펼치기/접기 아이콘(ccNC_D-map_guidance.png ① / ccNC_D-map_guideinfo.png):
        // 접힘: 바깥 모서리 ⌜ ⌟ (확장), 펼침: 안쪽 모서리 ⌟ ⌜ (축소).
        float outerL = onGrid(13f, u, inner), outerT = onGrid(13f, u, inner);
        float outerR = onGrid(35f, u, inner), outerB = onGrid(35f, u, inner);
        float arm = Math.round(9f * u);
        if (!expanded) {
            // 좌상단 ⌜
            canvas.drawLine(outerL, outerT, outerL + arm, outerT, line);
            canvas.drawLine(outerL, outerT, outerL, outerT + arm, line);
            // 우하단 ⌟
            canvas.drawLine(outerR, outerB, outerR - arm, outerB, line);
            canvas.drawLine(outerR, outerB, outerR, outerB - arm, line);
        } else {
            // 좌상단 안쪽 모서리 ⌟ (중심 쪽으로 접기)
            float inL = onGrid(21f, u, inner), inT = onGrid(21f, u, inner);
            float inR = onGrid(27f, u, inner), inB = onGrid(27f, u, inner);
            canvas.drawLine(inL, inT, inL - arm, inT, line);
            canvas.drawLine(inL, inT, inL, inT - arm, line);
            // 우하단 안쪽 모서리 ⌜
            canvas.drawLine(inR, inB, inR + arm, inB, line);
            canvas.drawLine(inR, inB, inR, inB + arm, line);
        }
    }

    /** One logical unit (the button is a 48 unit square) in device pixels. */
    private static float unit(float w, float h) {
        return Math.min(w, h) / 48f;
    }

    /** A logical stroke width as whole device pixels, never thinner than one pixel. */
    private static float strokePx(float logical, float unit) {
        return Math.max(1f, Math.round(logical * unit));
    }

    /**
     * Where a straight line goes in device pixels: on the pixel grid, so a stroke of an even width covers
     * whole pixel rows and a stroke of an odd width covers whole rows between two half pixel rows.
     */
    private static float onGrid(float logical, float unit, float stroke) {
        float px = logical * unit;
        return stroke % 2f == 0f ? Math.round(px) : Math.round(px - 0.5f) + 0.5f;
    }
}
