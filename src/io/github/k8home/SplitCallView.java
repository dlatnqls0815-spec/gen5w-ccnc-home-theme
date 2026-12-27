package io.github.k8home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 1.0.83: neev-c5g PhonePanelOverlay / PhoneCard 스타일의 분할 화면 전체 통화 오버레이.
 * 지도 오른쪽 분할 영역(x=1280..1920, 사이드 공조바 ON 시 x=1280..1844, y=0..626)을 ccNC 통화 카드로 채운다.
 */
final class SplitCallView extends FrameLayout {
    private static final int REFERENCE_WIDTH = 1920;

    private final LinearLayout card;
    private final GradientDrawable cardBg;
    private final GradientDrawable openBtnBg;
    private final GradientDrawable closeBtnBg;
    private final TextView openBtn;
    private final TextView closeBtn;
    private final TextView stateView;
    private final TextView callerView;
    private final TextView sourceView;
    private final TextView answerBtn;
    private final TextView rejectBtn;
    private final AvatarView avatarView;
    private int appliedNight = -1;

    SplitCallView(Context context, int displayWidth,
                  OnClickListener onAnswer, OnClickListener onReject,
                  OnClickListener onOpen, OnClickListener onClose) {
        super(context);
        float s = displayWidth / (float) REFERENCE_WIDTH;
        int pad = Math.round(12f * s);
        setPadding(pad, pad, pad, Math.round(10f * s));

        card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(Math.round(28f * s), Math.round(22f * s), Math.round(28f * s), Math.round(26f * s));
        cardBg = new GradientDrawable();
        cardBg.setCornerRadius(24f * s);
        card.setBackground(cardBg);
        addView(card, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Top row: state label (left) + open phone & close (right)
        LinearLayout topRow = new LinearLayout(context);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        stateView = new TextView(context);
        stateView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 22f * s);
        stateView.setTypeface(UiFonts.medium(context));
        stateView.setSingleLine(true);
        stateView.setEllipsize(TextUtils.TruncateAt.END);
        topRow.addView(stateView, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        openBtn = new TextView(context);
        openBtn.setText("↗");
        openBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 24f * s);
        openBtn.setGravity(Gravity.CENTER);
        openBtnBg = new GradientDrawable();
        openBtnBg.setCornerRadius(14f * s);
        openBtn.setBackground(openBtnBg);
        openBtn.setOnClickListener(onOpen);
        LinearLayout.LayoutParams openLp = new LinearLayout.LayoutParams(Math.round(52f * s), Math.round(48f * s));
        openLp.rightMargin = Math.round(10f * s);
        topRow.addView(openBtn, openLp);

        closeBtn = new TextView(context);
        closeBtn.setText("✕");
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 22f * s);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtnBg = new GradientDrawable();
        closeBtnBg.setCornerRadius(14f * s);
        closeBtn.setBackground(closeBtnBg);
        closeBtn.setOnClickListener(onClose);
        topRow.addView(closeBtn, new LinearLayout.LayoutParams(Math.round(52f * s), Math.round(48f * s)));
        card.addView(topRow, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // Center: avatar + caller name + source
        LinearLayout center = new LinearLayout(context);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        avatarView = new AvatarView(context);
        int avSz = Math.round(132f * s);
        LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(avSz, avSz);
        avLp.bottomMargin = Math.round(22f * s);
        center.addView(avatarView, avLp);

        callerView = new TextView(context);
        callerView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 36f * s);
        callerView.setTypeface(UiFonts.medium(context));
        callerView.setGravity(Gravity.CENTER);
        callerView.setSingleLine(true);
        callerView.setEllipsize(TextUtils.TruncateAt.END);
        center.addView(callerView, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        sourceView = new TextView(context);
        sourceView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 22f * s);
        sourceView.setGravity(Gravity.CENTER);
        sourceView.setSingleLine(true);
        LinearLayout.LayoutParams srcLp = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        srcLp.topMargin = Math.round(10f * s);
        center.addView(sourceView, srcLp);

        card.addView(center, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom: Answer (blue/green) & Reject/Hangup (red)
        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);

        answerBtn = buildActionButton(context, s, "수신", 0xff2b8ae2, onAnswer);
        LinearLayout.LayoutParams ansLp = new LinearLayout.LayoutParams(0, Math.round(84f * s), 1f);
        ansLp.rightMargin = Math.round(14f * s);
        actions.addView(answerBtn, ansLp);

        rejectBtn = buildActionButton(context, s, "거절", 0xffd6454b, onReject);
        LinearLayout.LayoutParams rejLp = new LinearLayout.LayoutParams(0, Math.round(84f * s), 1f);
        actions.addView(rejectBtn, rejLp);

        card.addView(actions, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        setNight(true);
    }

    private static TextView buildActionButton(Context context, float s, String label, int color, OnClickListener click) {
        TextView btn = new TextView(context);
        btn.setText(UiText.t(context, label));
        btn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26f * s);
        btn.setTextColor(0xffffffff);
        btn.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(42f * s);
        bg.setColor(color);
        btn.setBackground(bg);
        btn.setOnClickListener(click);
        return btn;
    }

    void setNight(boolean night) {
        int n = night ? 1 : 0;
        if (n == appliedNight) return;
        appliedNight = n;
        setBackgroundColor(night ? 0xff1b1a1b : 0xff686765);
        cardBg.setColor(night ? 0xff2f2e2d : 0xff525150);
        cardBg.setStroke(2, night ? 0x26ffffff : 0x33ffffff);
        int fg = 0xfff4f2ef;
        int muted = night ? 0xffa9a7a4 : 0xffd6d4d0;
        callerView.setTextColor(fg);
        sourceView.setTextColor(muted);
        stateView.setTextColor(night ? 0xff7ee2b0 : 0xffb8f5d6);
        openBtnBg.setColor(night ? 0xff3f3e3d : 0xff464544);
        closeBtnBg.setColor(night ? 0xff3f3e3d : 0xff464544);
        openBtn.setTextColor(fg);
        closeBtn.setTextColor(fg);
        avatarView.setNight(night);
    }

    void updateText() {
        int code = PopupGuardService.callStateCode;
        boolean incoming = code == 6 || code == 9;
        String st = PopupGuardService.callStateLabel;
        if (st == null || st.isEmpty()) st = incoming ? "전화 수신 중" : "통화 진행 중";
        String lang = ThemePrefs.language(getContext());
        st = UiText.translate(lang, st);
        String elapsed = CallBannerView.formatElapsed(PopupGuardService.callStartedAt);
        stateView.setText(elapsed.isEmpty() ? st : st + "  " + elapsed);

        String who = PopupGuardService.callCaller;
        callerView.setText((who == null || who.isEmpty()) ? UiText.translate(lang, "전화 통화") : who);

        String src = PopupGuardService.callSource;
        sourceView.setText(UiText.translate(lang, (src == null || src.isEmpty()) ? "블루투스" : src));

        answerBtn.setVisibility(incoming ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams ansLp = (LinearLayout.LayoutParams) answerBtn.getLayoutParams();
        if (ansLp != null) ansLp.rightMargin = incoming ? Math.round(14f * (getResources().getDisplayMetrics().widthPixels / 1920f)) : 0;
        rejectBtn.setText(UiText.translate(lang, incoming ? "거절" : "통화 종료"));
    }

    private static final class AvatarView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF ovalRect = new android.graphics.RectF();
        private boolean night = true;

        AvatarView(Context context) { super(context); }

        void setNight(boolean night) {
            this.night = night;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float r = Math.min(w, h) * 0.5f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(night ? 0xff334252 : 0xffd7dce0);
            c.drawCircle(w * 0.5f, h * 0.5f, r, paint);
            paint.setColor(night ? 0xff8ab4d6 : 0xff3e4d59);
            c.drawCircle(w * 0.5f, h * 0.37f, r * 0.30f, paint);
            ovalRect.set(w * 0.22f, h * 0.55f, w * 0.78f, h * 0.92f);
            c.drawOval(ovalRect, paint);
        }
    }
}
