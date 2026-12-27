package io.github.k8home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 1.0.44: 홈 화면(라이브 지도 TextureView 위)과 지도 화면(NavBarService)에서 함께 쓰는
 * ccNC 스타일 플로팅 통화 정보 배너(주간 #686765 / 야간 #1b1a1b).
 */
final class CallBannerView extends LinearLayout {
    /** 우리 통화 카드(홈·지도) 켬/끔 스위치. */
    static final boolean ENABLED = true;

    private static final int REFERENCE_WIDTH = 1920;

    private final TextView subView;
    private final TextView whoView;
    private final TextView answerBtn;
    private final TextView rejectBtn;
    private final TextView openBtn;
    private final GradientDrawable bgDrawable;
    private final GradientDrawable closeBgDrawable;
    private int appliedNight = -1;

    CallBannerView(Context context, int displayWidth, OnClickListener onOpen, OnClickListener onClose) {
        this(context, displayWidth, null, null, onOpen, onClose);
    }

    CallBannerView(Context context, int displayWidth,
                   OnClickListener onAnswer, OnClickListener onReject,
                   OnClickListener onOpen, OnClickListener onClose) {
        super(context);
        float s = displayWidth / (float) REFERENCE_WIDTH;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(Math.round(18f * s), 0, Math.round(14f * s), 0);

        bgDrawable = new GradientDrawable();
        bgDrawable.setCornerRadius(24f * s);
        bgDrawable.setStroke(Math.max(1, Math.round(1.5f * s)), 0x38ffffff);
        setBackground(bgDrawable);

        int icoSz = Math.round(58f * s);
        View ico = new View(context) {
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path phonePath = new Path();
            @Override protected void onDraw(Canvas c) {
                float r = Math.min(getWidth(), getHeight()) * 0.5f;
                p.setStyle(Paint.Style.FILL);
                p.setColor(0xff22a866);
                c.drawCircle(getWidth() * 0.5f, getHeight() * 0.5f, r, p);
                float sc = getWidth() / 44f;
                c.save();
                c.translate(10f * sc, 10f * sc);
                c.scale(sc, sc);
                p.setColor(0xffffffff);
                phonePath.reset();
                phonePath.moveTo(6.6f, 10.8f);
                phonePath.cubicTo(8.1f, 13.7f, 10.3f, 15.9f, 13.2f, 17.4f);
                phonePath.lineTo(15.4f, 15.2f);
                phonePath.lineTo(16.4f, 15.0f);
                phonePath.lineTo(20.0f, 15.6f);
                phonePath.lineTo(21.0f, 16.6f);
                phonePath.lineTo(21.0f, 20.0f);
                phonePath.lineTo(20.0f, 21.0f);
                phonePath.cubicTo(10.6f, 21.0f, 3.0f, 13.4f, 3.0f, 4.0f);
                phonePath.lineTo(4.0f, 3.0f);
                phonePath.lineTo(7.5f, 3.0f);
                phonePath.lineTo(8.5f, 4.0f);
                phonePath.lineTo(9.1f, 7.6f);
                phonePath.lineTo(8.9f, 8.6f);
                phonePath.close();
                c.drawPath(phonePath, p);
                c.restore();
            }
        };
        LinearLayout.LayoutParams icoLp = new LinearLayout.LayoutParams(icoSz, icoSz);
        icoLp.rightMargin = Math.round(18f * s);
        addView(ico, icoLp);

        LinearLayout meta = new LinearLayout(context);
        meta.setOrientation(VERTICAL);
        subView = new TextView(context);
        subView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f * s);
        subView.setTypeface(UiFonts.medium(context));
        subView.setTextColor(0xff7ee2b0);
        subView.setSingleLine(true);
        subView.setEllipsize(TextUtils.TruncateAt.END);
        whoView = new TextView(context);
        whoView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 29f * s);
        whoView.setTypeface(UiFonts.medium(context));
        whoView.setTextColor(0xffffffff);
        whoView.setSingleLine(true);
        whoView.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(subView);
        meta.addView(whoView);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        metaLp.rightMargin = Math.round(14f * s);
        addView(meta, metaLp);

        if (onAnswer != null && onReject != null) {
            int actSz = Math.round(56f * s);
            answerBtn = new TextView(context);
            answerBtn.setText(UiText.t(context, "받기"));
            answerBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * s);
            answerBtn.setTypeface(UiFonts.medium(context));
            answerBtn.setTextColor(0xffffffff);
            answerBtn.setGravity(Gravity.CENTER);
            GradientDrawable ansBg = new GradientDrawable();
            ansBg.setShape(GradientDrawable.OVAL);
            ansBg.setColor(0xff2b8ae2);
            answerBtn.setBackground(ansBg);
            answerBtn.setOnClickListener(onAnswer);
            LinearLayout.LayoutParams ansLp = new LinearLayout.LayoutParams(actSz, actSz);
            ansLp.rightMargin = Math.round(10f * s);
            addView(answerBtn, ansLp);

            rejectBtn = new TextView(context);
            rejectBtn.setText(UiText.t(context, "끊기"));
            rejectBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f * s);
            rejectBtn.setTypeface(UiFonts.medium(context));
            rejectBtn.setTextColor(0xffffffff);
            rejectBtn.setGravity(Gravity.CENTER);
            GradientDrawable rejBg = new GradientDrawable();
            rejBg.setShape(GradientDrawable.OVAL);
            rejBg.setColor(0xffd6454b);
            rejectBtn.setBackground(rejBg);
            rejectBtn.setOnClickListener(onReject);
            LinearLayout.LayoutParams rejLp = new LinearLayout.LayoutParams(actSz, actSz);
            rejLp.rightMargin = Math.round(10f * s);
            addView(rejectBtn, rejLp);
            openBtn = null;
        } else {
            answerBtn = null;
            rejectBtn = null;
            openBtn = new TextView(context);
            openBtn.setText(UiText.t(context, "통화 화면"));
            openBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 21f * s);
            openBtn.setTextColor(0xffffffff);
            openBtn.setGravity(Gravity.CENTER);
            GradientDrawable openBg = new GradientDrawable();
            openBg.setCornerRadius(30f * s);
            openBg.setColor(0xff1e8a79);
            openBtn.setBackground(openBg);
            openBtn.setOnClickListener(onOpen);
            LinearLayout.LayoutParams openLp = new LinearLayout.LayoutParams(
                Math.round(128f * s), Math.round(58f * s));
            openLp.rightMargin = Math.round(12f * s);
            addView(openBtn, openLp);
        }

        TextView closeBtn = new TextView(context);
        closeBtn.setText("✕");
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, 22f * s);
        closeBtn.setTextColor(0xffe4e2df);
        closeBtn.setGravity(Gravity.CENTER);
        closeBgDrawable = new GradientDrawable();
        closeBgDrawable.setShape(GradientDrawable.OVAL);
        closeBtn.setBackground(closeBgDrawable);
        closeBtn.setOnClickListener(onClose);
        int clsSz = Math.round(54f * s);
        addView(closeBtn, new LinearLayout.LayoutParams(clsSz, clsSz));

        setOnClickListener(onOpen);
        setNight(true);
    }

    static int widthPx(int displayWidth) {
        return Math.round(660f * (displayWidth / (float) REFERENCE_WIDTH));
    }

    static int heightPx(int displayWidth) {
        return Math.round(110f * (displayWidth / (float) REFERENCE_WIDTH));
    }

    void setNight(boolean night) {
        int n = night ? 1 : 0;
        if (n == appliedNight) return;
        appliedNight = n;
        bgDrawable.setColor(night ? 0xff1b1a1b : 0xff686765);
        closeBgDrawable.setColor(night ? 0xff2f2e2d : 0xff525150);
        subView.setTextColor(night ? 0xff7ee2b0 : 0xffb8f5d6);
    }

    void updateText() {
        String st = PopupGuardService.callStateLabel;
        if (st == null || st.isEmpty()) st = "통화 진행 중";
        String src = PopupGuardService.callSource;
        String elapsed = formatElapsed(PopupGuardService.callStartedAt);
        String lang = ThemePrefs.language(getContext());
        StringBuilder sb = new StringBuilder(UiText.translate(lang, st));
        if (src != null && !src.isEmpty()) sb.append(" · ").append(UiText.translate(lang, src));
        if (!elapsed.isEmpty()) sb.append("  ").append(elapsed);
        String nextSub = sb.toString();
        if (!nextSub.equals(subView.getText().toString())) subView.setText(nextSub);
        String who = PopupGuardService.callCaller;
        String nextWho = (who == null || who.isEmpty()) ? UiText.translate(lang, "전화 통화") : who;
        if (!nextWho.equals(whoView.getText().toString())) whoView.setText(nextWho);
        if (answerBtn != null && rejectBtn != null) {
            int code = PopupGuardService.callStateCode;
            boolean incoming = code == 6 || code == 9;
            int vis = incoming ? View.VISIBLE : View.GONE;
            if (answerBtn.getVisibility() != vis) answerBtn.setVisibility(vis);
            String nextRej = UiText.translate(lang, incoming ? "거절" : "끊기");
            if (!nextRej.equals(rejectBtn.getText().toString())) rejectBtn.setText(nextRej);
        }
    }

    static String formatElapsed(long startedAt) {
        if (startedAt <= 0L) return "";
        long sec = Math.max(0L, (SystemClock.elapsedRealtime() - startedAt) / 1000L);
        long m = sec / 60L, s = sec % 60L;
        return (m < 10 ? "0" : "") + m + ":" + (s < 10 ? "0" : "") + s;
    }
}
