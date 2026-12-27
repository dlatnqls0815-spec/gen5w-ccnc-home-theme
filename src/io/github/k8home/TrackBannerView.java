package io.github.k8home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 1.0.179 (이슈 #30 개선 3): 순정 우측 미디어 팝업 차단 시 선택적으로 띄우는 상단 ccNC 스타일 곡/방송 변경 배너.
 * - 터치 투과(FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE), 네이티브 View 만 사용해 WebView 부하 0.
 * - 1920x720(12.3인치)과 1280x720(8인치) 모두 자동 비율 스케일링.
 */
final class TrackBannerView extends LinearLayout {
    private final ImageView artView;
    private final TextView badgeView;
    private final TextView titleView;
    private final TextView subView;
    private final GradientDrawable bg;
    private final GradientDrawable badgeBg;
    private final float scale;
    private boolean night = true;

    static int widthPx(int displayWidth) {
        float s = VoiceOverlayView.scaleForWidth(displayWidth);
        return Math.min(Math.round(560f * s), Math.max(360, displayWidth - Math.round(80f * s)));
    }

    static int heightPx(int displayWidth) {
        return Math.round(78f * VoiceOverlayView.scaleForWidth(displayWidth));
    }

    TrackBannerView(Context context, int displayWidth) {
        super(context);
        this.scale = VoiceOverlayView.scaleForWidth(displayWidth);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        int padH = dp(16), padV = dp(10);
        setPadding(padH, padV, padH, padV);

        bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        setBackground(bg);

        artView = new ImageView(context);
        artView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        LayoutParams artLp = new LayoutParams(dp(52), dp(52));
        artLp.rightMargin = dp(14);
        addView(artView, artLp);

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(VERTICAL);
        textCol.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams colLp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        addView(textCol, colLp);

        LinearLayout topRow = new LinearLayout(context);
        topRow.setOrientation(HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        textCol.addView(topRow, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(dp(6));
        badgeView = new TextView(context);
        badgeView.setSingleLine(true);
        badgeView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * scale);
        badgeView.setTypeface(UiFonts.medium(context));
        badgeView.setPadding(dp(7), dp(2), dp(7), dp(2));
        badgeView.setBackground(badgeBg);
        LayoutParams badgeLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        badgeLp.rightMargin = dp(8);
        topRow.addView(badgeView, badgeLp);

        titleView = new TextView(context);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 23f * scale);
        titleView.setTypeface(UiFonts.medium(context));
        topRow.addView(titleView, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        subView = new TextView(context);
        subView.setSingleLine(true);
        subView.setEllipsize(TextUtils.TruncateAt.END);
        subView.setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f * scale);
        subView.setTypeface(UiFonts.regular(context));
        LayoutParams subLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(2);
        textCol.addView(subView, subLp);

        setNight(true);
    }

    private int dp(float px) {
        return Math.max(1, Math.round(px * scale));
    }

    void setNight(boolean isNight) {
        night = isNight;
        if (night) {
            bg.setColor(0xEE181B20);
            bg.setStroke(Math.max(1, dp(1.5f)), 0x44FFFFFF);
            badgeBg.setColor(0x333CC6B2);
            badgeView.setTextColor(0xFF6BE8D6);
            titleView.setTextColor(0xFFF6F7F9);
            subView.setTextColor(0xFFB5BDC8);
        } else {
            bg.setColor(0xF2F3F4F6);
            bg.setStroke(Math.max(1, dp(1.5f)), 0x331B2430);
            badgeBg.setColor(0x22177D71);
            badgeView.setTextColor(0xFF0E6C61);
            titleView.setTextColor(0xFF14181F);
            subView.setTextColor(0xFF4F5A68);
        }
    }

    static String sourceLabel(String source) {
        if ("bt".equals(source)) return "BT";
        if ("usb".equals(source)) return "USB";
        if ("fm".equals(source)) return "FM";
        if ("am".equals(source)) return "AM";
        if ("radio".equals(source)) return "RADIO";
        if ("dmb".equals(source)) return "DMB";
        if ("melon".equals(source)) return "MELON";
        if ("genie".equals(source)) return "GENIE";
        if ("carplay".equals(source)) return "CarPlay";
        if ("aa".equals(source)) return "AA";
        if ("nature".equals(source)) return "NATURE";
        return "MEDIA";
    }

    void update(String source, String title, String subtitle, String cachedCoverDataUrl) {
        badgeView.setText(sourceLabel(source));
        titleView.setText(title == null ? "" : title);
        String sub = subtitle == null ? "" : subtitle.trim();
        if (sub.isEmpty()) {
            subView.setVisibility(GONE);
        } else {
            subView.setVisibility(VISIBLE);
            subView.setText(sub);
        }
        Bitmap bmp = decodeThumb(cachedCoverDataUrl);
        if (bmp != null) {
            artView.setImageBitmap(bmp);
            artView.setVisibility(VISIBLE);
        } else {
            artView.setImageDrawable(null);
            artView.setVisibility(GONE);
        }
    }

    private static Bitmap decodeThumb(String dataUrl) {
        if (dataUrl == null || dataUrl.isEmpty()) return null;
        int comma = dataUrl.indexOf(',');
        if (comma <= 0 || comma + 1 >= dataUrl.length()) return null;
        try {
            byte[] raw = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            o.inJustDecodeBounds = false;
            o.inSampleSize = 1;
            while (Math.max(o.outWidth, o.outHeight) / o.inSampleSize > 128) o.inSampleSize *= 2;
            return BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}
